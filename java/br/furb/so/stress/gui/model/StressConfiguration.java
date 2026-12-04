package br.furb.so.stress.gui.model;

import java.util.Objects;
import java.util.OptionalInt;
import java.util.Set;

/** Configuracao imutavel da simulacao apresentada pela interface grafica. */
public record StressConfiguration(
    Set<Integer> nucleosSelecionados,
    int cargaPercentual,
    OptionalInt duracaoSegundos,
    StressMode mode
) {
    public StressConfiguration(Set<Integer> nucleosSelecionados, int cargaPercentual, OptionalInt duracaoSegundos) {
        this(nucleosSelecionados, cargaPercentual, duracaoSegundos, StressMode.TODOS);
    }

    public StressConfiguration {
        nucleosSelecionados = Set.copyOf(nucleosSelecionados);
        Objects.requireNonNull(mode, "mode");
        Objects.requireNonNull(duracaoSegundos, "duracaoSegundos");
        if (nucleosSelecionados.isEmpty() || nucleosSelecionados.stream().anyMatch(core -> core < 0)) {
            throw new IllegalArgumentException("Selecione ao menos um nucleo com indice nao negativo");
        }
        if (cargaPercentual < 1 || cargaPercentual > 100) {
            throw new IllegalArgumentException("A carga deve estar entre 1 e 100");
        }
        if (duracaoSegundos.isPresent() && duracaoSegundos.getAsInt() <= 0) {
            throw new IllegalArgumentException("A duracao deve ser positiva");
        }
    }
}
