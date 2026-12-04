package br.furb.so.stress.metrics;

/** Metricas de uma janela de amostragem; carga do sistema em [0, 1] ou NaN. */
public record StressStats(
    long tempoDecorridoMs,
    int totalThreads,
    double[] utilizacao,
    double[] iteracoesPorSeg,
    double cargaSistema
) {
    private static final int HEADER = 2;

    /**
     * Calcula as metricas entre duas amostras do buffer nativo (layout em stress_engine.h):
     * [0] tempo real (ns), [1] threads, e para cada thread i: [2+2i] CPU (ns), [3+2i] iteracoes.
     */
    public static StressStats delta(long[] anterior, long[] atual, double cargaSistema) {
        int n = (int) atual[1];
        double[] util = new double[n];
        double[] ips = new double[n];

        long deltaReal = atual[0] - anterior[0];
        long tempoDecorridoMs = atual[0] / 1_000_000L;

        if (deltaReal <= 0) {
            return new StressStats(tempoDecorridoMs, n, util, ips, cargaSistema);
        }

        double segundos = deltaReal / 1e9;

        for (int i = 0; i < n; i++) {
            int idxCpu = HEADER + i * 2;
            int idxIter = idxCpu + 1;

            long cpuAntes = idxCpu < anterior.length ? anterior[idxCpu] : 0L;
            long iterAntes = idxIter < anterior.length ? anterior[idxIter] : 0L;

            long deltaCpu = atual[idxCpu] - cpuAntes;
            long deltaIter = atual[idxIter] - iterAntes;

            double pct = deltaCpu * 100.0 / deltaReal;
            util[i] = Math.min(100.0, Math.max(0.0, pct));
            ips[i] = Math.max(0.0, deltaIter / segundos);
        }

        return new StressStats(tempoDecorridoMs, n, util, ips, cargaSistema);
    }
}
