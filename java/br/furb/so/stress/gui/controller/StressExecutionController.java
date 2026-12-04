package br.furb.so.stress.gui.controller;

import br.furb.so.stress.gui.model.StressConfiguration;
import br.furb.so.stress.gui.model.StressSchedule;
import br.furb.so.stress.jni.CpuStress;
import br.furb.so.stress.metrics.StressStats;
import java.lang.management.ManagementFactory;
import java.util.Arrays;
import java.util.Objects;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.DoubleSupplier;
import java.util.random.RandomGenerator;

/** Executa as chamadas JNI numa thread propria, fora da EDT do Swing. */
public final class StressExecutionController implements AutoCloseable {
    private static final long AMOSTRAGEM_PADRAO_MS = 500;
    /** Intervalo entre passos dos modos dinamicos (Circular, Escalonado, Carga oscilante, Aleatorio). */
    static final long INTERVALO_PASSO_MS = 1000;

    interface Bridge {
        boolean start(int[] cores, int[] loads);
        void stop();
        int snapshot(long[] buffer);
    }

    public record RunStart(boolean afinidadeFixada) {
    }

    private final Bridge bridge;
    private final Consumer<StressStats> aoReceberMetricas;
    private final Consumer<Throwable> aoFalhar;
    private final Runnable aoParar;
    private final Consumer<Set<Integer>> aoMudarNucleosAtivos;
    private final DoubleSupplier cargaSistema;
    private final ScheduledExecutorService control;

    private final long intervaloAmostragemMs;
    private final long intervaloPassoMs;
    private final RandomGenerator random;

    private ScheduledFuture<?> sampling;
    private ScheduledFuture<?> stepping;
    private StressSchedule schedule;

    private int activeCoreCount;
    private boolean engineActive;
    private long[] previous;
    private long startedNanos;
    private StressConfiguration configuration;

    private boolean running;

    public StressExecutionController(
         Consumer<StressStats> aoReceberMetricas, Consumer<Throwable> aoFalhar, Runnable aoParar,
         Consumer<Set<Integer>> aoMudarNucleosAtivos
    ) {
        this(new NativeBridge(), aoReceberMetricas, aoFalhar, aoParar, aoMudarNucleosAtivos, StressExecutionController::cargaSistema, AMOSTRAGEM_PADRAO_MS, INTERVALO_PASSO_MS);
    }

    StressExecutionController(
          Bridge bridge, Consumer<StressStats> aoReceberMetricas, Consumer<Throwable> aoFalhar,
          DoubleSupplier cargaSistema, long intervaloAmostragemMs
    ) {
        this(bridge, aoReceberMetricas, aoFalhar, () -> { }, activeCores -> { }, cargaSistema, intervaloAmostragemMs, INTERVALO_PASSO_MS);
    }

    StressExecutionController(
          Bridge bridge, Consumer<StressStats> aoReceberMetricas, Consumer<Throwable> aoFalhar,
          Runnable aoParar, Consumer<Set<Integer>> aoMudarNucleosAtivos, DoubleSupplier cargaSistema,
          long intervaloAmostragemMs, long intervaloPassoMs
    ) {
        this(bridge, aoReceberMetricas, aoFalhar, aoParar, aoMudarNucleosAtivos, cargaSistema, intervaloAmostragemMs, intervaloPassoMs, new Random());
    }

    StressExecutionController(
          Bridge bridge, Consumer<StressStats> aoReceberMetricas, Consumer<Throwable> aoFalhar,
          Runnable aoParar, Consumer<Set<Integer>> aoMudarNucleosAtivos, DoubleSupplier cargaSistema,
          long intervaloAmostragemMs, long intervaloPassoMs, RandomGenerator random
    ) {
        this.bridge = Objects.requireNonNull(bridge, "bridge");
        this.aoReceberMetricas = Objects.requireNonNull(aoReceberMetricas, "aoReceberMetricas");
        this.aoFalhar = Objects.requireNonNull(aoFalhar, "aoFalhar");
        this.aoParar = Objects.requireNonNull(aoParar, "aoParar");
        this.aoMudarNucleosAtivos = Objects.requireNonNull(aoMudarNucleosAtivos, "aoMudarNucleosAtivos");
        this.cargaSistema = Objects.requireNonNull(cargaSistema, "cargaSistema");

        if (intervaloAmostragemMs < 1) throw new IllegalArgumentException("intervaloAmostragemMs deve ser positivo");
        if (intervaloPassoMs < 1) throw new IllegalArgumentException("intervaloPassoMs deve ser positivo");
        this.intervaloAmostragemMs = intervaloAmostragemMs;
        this.intervaloPassoMs = intervaloPassoMs;
        this.random = Objects.requireNonNull(random, "random");

        control = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "cpu-stress-controller");
            thread.setDaemon(true);
            return thread;
        });
    }

    public CompletableFuture<RunStart> start(StressConfiguration configuration) {
        Objects.requireNonNull(configuration, "configuration");
        var result = new CompletableFuture<RunStart>();

        if (control.isShutdown()) {
            result.completeExceptionally(new IllegalStateException("O controlador foi encerrado"));
            return result;
        }

        control.execute(() -> startOnControlThread(configuration, result));
        return result;
    }

    public CompletableFuture<Void> stop() {
        var result = new CompletableFuture<Void>();
        if (control.isShutdown()) {
            result.complete(null);
            return result;
        }

        control.execute(() -> {
            try {
                stopOnControlThread();
                result.complete(null);
            } catch (Throwable failure) {
                result.completeExceptionally(failure);
                notifyFailure(failure);
            }
        });

        return result;
    }

    private void startOnControlThread(StressConfiguration nextConfiguration, CompletableFuture<RunStart> result) {
        if (running) {
            result.completeExceptionally(new IllegalStateException("O teste ja esta em execucao"));
            return;
        }

        try {
            StressSchedule nextSchedule = new StressSchedule(nextConfiguration, random);
            StressSchedule.Step step = nextSchedule.current();

            int[] cores = step.nucleosComoArray();
            boolean afinidadeFixada = startEngine(cores, step.cargaPercentual());

            this.configuration = nextConfiguration;
            this.schedule = nextSchedule;
            this.startedNanos = System.nanoTime();
            this.running = true;

            publishActiveCores(cores);
            scheduleSampling();

            if (nextSchedule.isDynamic()) {
                stepping = control.scheduleWithFixedDelay(this::advanceScheduleOnControlThread, intervaloPassoMs, intervaloPassoMs, TimeUnit.MILLISECONDS);
            }

            result.complete(new RunStart(afinidadeFixada));
        } catch (Throwable failure) {
            result.completeExceptionally(failure);
            notifyFailure(failure);
        }
    }

    private boolean startEngine(int[] cores, int cargaPercentual) {
        int[] loads = new int[cores.length];
        Arrays.fill(loads, cargaPercentual);

        boolean afinidadeFixada = bridge.start(cores, loads);

        engineActive = true;
        activeCoreCount = cores.length;
        previous = null;

        return afinidadeFixada;
    }

    private void stopEngine() {
        if (!engineActive) return;
        engineActive = false;
        bridge.stop();
    }

    private void scheduleSampling() {
        sampling = control.scheduleAtFixedRate(this::sampleOnControlThread, 0, intervaloAmostragemMs, TimeUnit.MILLISECONDS);
    }

    private void publishActiveCores(int[] cores) {
        Set<Integer> active = Arrays.stream(cores).boxed().collect(java.util.stream.Collectors.toUnmodifiableSet());
        try {
            aoMudarNucleosAtivos.accept(active);
        } catch (RuntimeException ignored) {
            // erro no callback da tela nao pode derrubar a thread de controle
        }
    }

    /** Troca o motor para o proximo passo do modo; o motor nativo so muda nucleos/carga reiniciando. */
    private void advanceScheduleOnControlThread() {
        if (!running) return;

        try {
            if (sampling != null) {
                sampling.cancel(false);
                sampling = null;
            }

            stopEngine();
            StressSchedule.Step next = schedule.advance();

            int[] cores = next.nucleosComoArray();

            startEngine(cores, next.cargaPercentual());
            publishActiveCores(cores);
            scheduleSampling();

            if (!schedule.isDynamic() && stepping != null) {
                stepping.cancel(false);
                stepping = null;
            }
        } catch (Throwable failure) {
            try {
                stopOnControlThread();
            } finally {
                notifyFailure(failure);
            }
        }
    }

    private void sampleOnControlThread() {
        if (!running) return;
        try {
            long[] current = new long[2 + 2 * activeCoreCount];
            bridge.snapshot(current);
            if (current[1] == 0) return;

            if (previous != null) {
                StressStats delta = StressStats.delta(previous, current, cargaSistema.getAsDouble());

                long tempoDecorridoMs = (System.nanoTime() - startedNanos) / 1_000_000L;
                aoReceberMetricas.accept(new StressStats(tempoDecorridoMs, delta.totalThreads(), delta.utilizacao(), delta.iteracoesPorSeg(), delta.cargaSistema()));
            }

            previous = current;
            if (configuration.duracaoSegundos().isPresent()
                && System.nanoTime() - startedNanos >= configuration.duracaoSegundos().getAsInt() * 1_000_000_000L) {
                stopOnControlThread();
            }
        } catch (Throwable failure) {
            try {
                stopOnControlThread();
            } finally {
                notifyFailure(failure);
            }
        }
    }

    private void stopOnControlThread() {
        if (!running) return;
        running = false;

        if (sampling != null) {
            sampling.cancel(false);
            sampling = null;
        }
        if (stepping != null) {
            stepping.cancel(false);
            stepping = null;
        }

        try {
            stopEngine();
        } finally {
            aoParar.run();
        }
    }

    @Override
    public synchronized void close() {
        if (control.isShutdown()) return;
        stop().join();
        control.shutdown();
    }

    private void notifyFailure(Throwable failure) {
        try {
            aoFalhar.accept(failure);
        } catch (RuntimeException ignored) {
            // idem: callback da tela nao derruba a thread de controle
        }
    }

    private static double cargaSistema() {
        var bean = ManagementFactory.getOperatingSystemMXBean();
        return bean instanceof com.sun.management.OperatingSystemMXBean sun ? sun.getCpuLoad() : Double.NaN;
    }

    private static final class NativeBridge implements Bridge {
        public boolean start(int[] cores, int[] loads) { return CpuStress.start(cores, loads); }
        public void stop() { CpuStress.stop(); }
        public int snapshot(long[] buffer) { return CpuStress.snapshot(buffer); }
    }
}
