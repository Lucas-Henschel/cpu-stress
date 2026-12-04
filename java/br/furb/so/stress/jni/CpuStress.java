package br.furb.so.stress.jni;

/**
 * Ponte para o motor nativo (global em C). Os nomes em native/jni_bridge.c derivam do pacote
 * e desta classe: renomear ou mover causa UnsatisfiedLinkError so em tempo de execucao.
 * Se mexer, ajuste jni_bridge.c e o CMakeLists.txt.
 */
public final class CpuStress {
    private CpuStress() {}

    static {
        try {
            System.loadLibrary("cpustress");
        } catch (UnsatisfiedLinkError e) {
            System.err.println("Nao foi possivel carregar a biblioteca nativa 'cpustress'.");
            System.err.println("Compile com:  cmake -B build && cmake --build build");
            System.err.println("E execute via scripts/run.sh (ou run.bat no Windows).");
            System.err.println("Detalhe: " + e.getMessage());
            System.exit(1);
        }
    }

    public static int snapshotSize(int nThreads) {
        return 2 + 2 * nThreads;
    }

    public static native int cpuCount();

    /**
     * Inicia uma thread por posicao de {@code loads} (carga em [1, 100]); {@code cores} pode ser
     * null. Retorna false se as threads nao puderam ser fixadas nos nucleos (ex.: macOS).
     *
     * @throws IllegalStateException se os argumentos forem invalidos, o motor ja estiver rodando
     *         ou o SO recusar fixar um nucleo
     */
    public static native boolean start(int[] cores, int[] loads);

    public static native void stop();

    /** Preenche o buffer e retorna as posicoes usadas; lanca IllegalArgumentException se for pequeno. */
    public static native int snapshot(long[] buffer);

    /** Habilita sequencias ANSI no console do Windows; no-op em Linux/macOS. */
    public static native void enableVtMode();
}
