package br.furb.so.stress.gui.model;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.random.RandomGenerator;

/**
 * Sequencia de passos (nucleos + carga) que um modo de estresse executa ao longo do tempo.
 * Os modos estaticos tem um unico passo; os dinamicos trocam de passo a cada intervalo.
 * Nao e thread-safe: o controlador usa a instancia apenas na sua thread de controle.
 */
public final class StressSchedule {
    /** Degraus da rampa do modo Oscilante, do piso (1/4 da carga) ate a carga configurada. */
    static final int NIVEIS_OSCILACAO = 5;

    /** Um estado do motor nativo: quais nucleos rodam e com qual carga. */
    public record Step(List<Integer> cores, int cargaPercentual) {
        public Step {
            cores = List.copyOf(cores);
        }

        public int[] nucleosComoArray() {
            return cores.stream().mapToInt(Integer::intValue).toArray();
        }
    }

    private final StressMode mode;
    private final List<Integer> cores;
    private final int cargaAlta;
    private final List<Integer> cargasOscilacao;
    private final RandomGenerator random;
    private int index;
    private int faseOscilacao;
    private Step current;

    public StressSchedule(StressConfiguration configuration, RandomGenerator random) {
        Objects.requireNonNull(configuration, "configuration");
        this.random = Objects.requireNonNull(random, "random");
        this.mode = configuration.mode();
        this.cores = CoreSelection.resolve(configuration.nucleosSelecionados(), mode);
        this.cargaAlta = configuration.cargaPercentual();
        this.cargasOscilacao = cargasOscilacao(cargaAlta);
        this.index = mode == StressMode.ALEATORIO ? random.nextInt(cores.size()) : 0;
        this.current = build();
    }

    public Step current() {
        return current;
    }

    /** Indica se ainda havera troca de passo; falso para modos estaticos ou rampa ja completa. */
    public boolean isDynamic() {
        return switch (mode) {
            case TODOS, PARES, IMPARES -> false;
            case CIRCULAR, ALEATORIO -> cores.size() > 1;
            case ESCALONADO -> index < cores.size() - 1;
            case OSCILANTE -> cargasOscilacao.size() > 1;
        };
    }

    /** Avanca para o proximo passo e o retorna; sem efeito quando o modo nao e dinamico. */
    public Step advance() {
        if (!isDynamic()) {
            return current;
        }
        switch (mode) {
            case CIRCULAR -> index = (index + 1) % cores.size();
            case ESCALONADO -> index++;
            case OSCILANTE -> faseOscilacao = (faseOscilacao + 1) % (2 * (cargasOscilacao.size() - 1));
            case ALEATORIO -> {
                // Sorteia entre os demais nucleos para garantir troca a cada passo.
                int next = random.nextInt(cores.size() - 1);
                index = next >= index ? next + 1 : next;
            }
            default -> throw new IllegalStateException("Modo estatico nao avanca: " + mode);
        }
        current = build();
        return current;
    }

    private Step build() {
        return switch (mode) {
            case TODOS, PARES, IMPARES -> new Step(cores, cargaAlta);
            case CIRCULAR, ALEATORIO -> new Step(List.of(cores.get(index)), cargaAlta);
            case ESCALONADO -> new Step(cores.subList(0, index + 1), cargaAlta);
            case OSCILANTE -> new Step(cores, oscillationLoad());
        };
    }

    /**
     * Onda triangular: comeca na carga configurada, desce um degrau por passo ate o piso e
     * sobe de volta, sem saltar direto de um extremo ao outro.
     */
    private int oscillationLoad() {
        int top = cargasOscilacao.size() - 1;
        int distanceFromTop = faseOscilacao <= top ? faseOscilacao : 2 * top - faseOscilacao;
        return cargasOscilacao.get(top - distanceFromTop);
    }

    /** Degraus crescentes e distintos entre 1/4 da carga (minimo 1%) e a carga configurada. */
    static List<Integer> cargasOscilacao(int cargaAlta) {
        int lowLoad = Math.max(1, cargaAlta / 4);
        var loads = new ArrayList<Integer>();
        for (int level = 0; level < NIVEIS_OSCILACAO; level++) {
            int load = lowLoad + Math.round((cargaAlta - lowLoad) * level / (float) (NIVEIS_OSCILACAO - 1));
            if (loads.isEmpty() || loads.get(loads.size() - 1) != load) {
                loads.add(load);
            }
        }
        return List.copyOf(loads);
    }
}