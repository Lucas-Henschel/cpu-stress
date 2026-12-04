package br.furb.so.stress.gui.view;

import br.furb.so.stress.gui.controller.StressExecutionController;
import br.furb.so.stress.gui.model.RealStressMetrics;
import br.furb.so.stress.gui.model.StressConfiguration;
import br.furb.so.stress.metrics.StressStats;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.util.OptionalInt;
import java.util.Set;
import javax.swing.BorderFactory;
import javax.swing.JFrame;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;

/** Janela principal: configuracao a esquerda, monitoramento ao centro. */
public final class StressDashboardFrame extends JFrame {
    private final ConfigurationPanel configuration;
    private final MonitoringPanel monitoring;
    private final StressExecutionController controller;
    private boolean runEnded;

    private StressConfiguration startedConfiguration;
    private StressConfiguration activeConfiguration;

    public StressDashboardFrame() {
        super("CPU Stress");

        int coreCount = Runtime.getRuntime().availableProcessors();
        configuration = new ConfigurationPanel(coreCount, this::iniciarTeste, this::pararTeste);
        monitoring = new MonitoringPanel(coreCount);
        controller = new StressExecutionController(this::aoReceberMetricas, this::aoFalhar, this::aoParar, this::aoMudarNucleosAtivos);

        setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);
        JPanel content = new JPanel(new BorderLayout());
        configuration.setBorder(BorderFactory.createCompoundBorder(
            BorderFactory.createMatteBorder(0, 0, 0, 1, javax.swing.UIManager.getColor("Separator.foreground")),
            configuration.getBorder()));

        content.add(configuration, BorderLayout.WEST);
        content.add(monitoring, BorderLayout.CENTER);
        setContentPane(content);
        setMinimumSize(new Dimension(900, 640));
        setSize(1100, 740);
        setLocationRelativeTo(null);

        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent event) {
                pararTeste();
            }

            @Override
            public void windowClosed(WindowEvent event) {
                pararTeste();
            }
        });
    }

    private void iniciarTeste() {
        try {
            runEnded = false;
            startedConfiguration = configuration.lerConfiguracao();
            activeConfiguration = startedConfiguration;
            configuration.definirErroExecucao(null);
            configuration.definirIniciando(true);

            controller.start(activeConfiguration).whenComplete((run, failure) -> SwingUtilities.invokeLater(() -> {
                if (failure != null) {
                    configuration.definirIniciando(false);
                    Throwable cause = failure.getCause() == null ? failure : failure.getCause();
                    configuration.definirErroExecucao("Erro: " + cause.getMessage());
                    return;
                }
                configuration.definirEmExecucao(true);
                monitoring.definirEmExecucao(true, run.afinidadeFixada());
            }));
        } catch (RuntimeException invalid) {
            configuration.definirErroExecucao("Erro: " + invalid.getMessage());
        }
    }

    private void aoReceberMetricas(StressStats stats) {
        SwingUtilities.invokeLater(() -> aplicarMetricas(stats));
    }

    private void aoMudarNucleosAtivos(Set<Integer> activeCores) {
        SwingUtilities.invokeLater(() -> aplicarNucleosAtivos(activeCores));
    }

    /** Associa as metricas das threads nativas aos nucleos em teste. Roda na EDT. */
    void aplicarMetricas(StressStats stats) {
        if (activeConfiguration != null) {
            monitoring.atualizarMetricas(RealStressMetrics.from(activeConfiguration, stats), stats.tempoDecorridoMs());
        }
    }

    /** Troca os nucleos usados para mapear as metricas (passo atual do modo). Roda na EDT. */
    void aplicarNucleosAtivos(Set<Integer> activeCores) {
        if (runEnded) {
            return;
        }
        int load = startedConfiguration != null ? startedConfiguration.cargaPercentual() : 1;
        activeConfiguration = new StressConfiguration(activeCores, load, OptionalInt.empty());
    }

    private void pararTeste() {
        controller.stop();
    }

    private void aoParar() {
        SwingUtilities.invokeLater(() -> {
            activeConfiguration = null;
            startedConfiguration = null;
            runEnded = true;
            configuration.definirEmExecucao(false);
            monitoring.definirEmExecucao(false);
        });
    }

    private void aoFalhar(Throwable failure) {
        SwingUtilities.invokeLater(() -> {
            configuration.definirErroExecucao("Erro: " + failure.getMessage());
            configuration.definirIniciando(false);
        });
    }

    @Override
    public void dispose() {
        controller.close();
        super.dispose();
    }
}
