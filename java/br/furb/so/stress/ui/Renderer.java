package br.furb.so.stress.ui;

import br.furb.so.stress.cli.Args;
import br.furb.so.stress.metrics.StressStats;

/** Apresentacao das metricas no console. */
public interface Renderer {
    /** Chamado uma vez, antes da primeira atualizacao. */
    void start(int cpuCount, Args args, boolean afinidadeFixada);

    /** Chamado a cada janela de amostragem (1s). */
    void render(StressStats stats);

    /** Chamado uma vez no encerramento. */
    void close();
}
