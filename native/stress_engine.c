#include "stress_engine.h"
#include "platform.h"

#include <math.h>
#include <stdatomic.h>
#include <stdbool.h>
#include <stdlib.h>

/* Iteracoes por lote. A flag de parada e o relogio de CPU sao lidos uma vez por
   lote, nao por iteracao (senao a vazao cai). 2000 iteracoes levam ~0,1 ms,
   cabendo na cota de --load=1. */
#define BATCH 2000

/* _Alignas(64): um worker por linha de cache, evitando false sharing entre os
   contadores de threads distintas.
   cpu = nucleo onde fixar (-1 = escalonador decide).
   pin_status = escrito pela worker apos tentar fixar, lido por stress_start(). */
typedef struct {
    _Alignas(64) atomic_uint_fast64_t iterations;
    atomic_uint_fast64_t cpu_ns;
    int load_pct;
    int cpu;
    _Atomic int pin_status;
} worker_t;

#define PIN_PENDENTE 2
#define PIN_TIMEOUT_MS 5000
#define WORKER_ALIGN 64

_Static_assert(_Alignof(worker_t) == WORKER_ALIGN,
               "worker_t deve estar alinhado em 64 bytes");
_Static_assert(sizeof(worker_t) == WORKER_ALIGN,
               "worker_t deve ocupar exatamente uma linha de cache");

static atomic_bool g_running = false;

/* Arena de workers: alocada uma vez e NUNCA liberada. Assim um snapshot que
   ja leu o ponteiro nunca acessa memoria liberada, sem precisar de mutex.
   Custo fixo: 1024 * 64 B = 64 KiB. */
static _Atomic(worker_t *) g_workers = NULL;

/* Tocado somente pela thread de controle (start/stop). */
static platform_thread_t *g_threads = NULL;

/* Atomicas porque o snapshot as le de outra thread. */
static _Atomic int g_n_threads = 0;
static _Atomic uint64_t g_start_ns = 0;
static _Atomic uint64_t g_stop_ns = 0;

/* Contador de geracao (seqlock): impar = start em curso, par = publicado.
   O snapshot o le antes e depois; se mudou, devolve "motor inativo". */
static _Atomic unsigned g_generation = 0;

static void marcar_transicao(void) {
    atomic_fetch_add_explicit(&g_generation, 1u, memory_order_acq_rel);
}

#define DUTY_WINDOW_NS (100ull * 1000000ull)

/* Estado do duty cycle de uma worker.
   fim_janela = fim da janela atual (relogio monotonico).
   alvo_cpu   = tempo de CPU da thread em que a cota acumulada se esgota. */
typedef struct {
    uint64_t fim_janela;
    uint64_t alvo_cpu;
} duty_t;

/* Em cada janela a thread gasta sua cota de CPU e dorme o resto. Usa tempo de
   CPU da thread (nao de parede) e a cota e cumulativa: excessos e sonos longos
   demais sao descontados da janela seguinte. */
static void duty_cycle_pause(const worker_t *w, duty_t *d, uint64_t cpu) {
    if (w->load_pct >= 100) return;

    uint64_t agora = platform_monotonic_ns();
    if (cpu < d->alvo_cpu && agora < d->fim_janela) return;

    if (agora < d->fim_janela) {
        platform_sleep_ms((int)((d->fim_janela - agora) / 1000000ull));
        agora = platform_monotonic_ns();
    }

    /* A nova janela comeca onde a anterior terminou, para nao contar o mesmo
       intervalo duas vezes. */
    uint64_t inicio = (agora > d->fim_janela) ? agora : d->fim_janela;
    uint64_t fim = inicio + DUTY_WINDOW_NS;
    d->alvo_cpu += (fim - d->fim_janela) * (uint64_t)w->load_pct / 100ull;
    d->fim_janela = fim;

    /* Limita o credito acumulado a 2 janelas, para a thread nao rodar a 100%
       pagando divida antiga. Com 1 janela, --load=99 mediria ~94% no Windows. */
    if (d->alvo_cpu > cpu + 2 * DUTY_WINDOW_NS) {
        d->alvo_cpu = cpu + 2 * DUTY_WINDOW_NS;
    }
}

static void worker_main(void *arg) {
    worker_t *w = (worker_t *)arg;
    volatile double sink = 0.0;      /* impede eliminacao do loop com -O2 */

    /* Semente uniforme entre threads, de proposito. Sementes diferentes davam
       trajetorias numericas distintas e um salto de ~4,7x em iteracoes/s
       (limitado por latencia vs. por vazao): a metrica media o indice da
       thread, nao o hardware. NAO variar por thread. */
    double x = 1.0;

    /* Fixa o nucleo aqui, na propria thread, antes do primeiro lote. */
    int pin = (w->cpu >= 0) ? platform_pin_current_thread(w->cpu)
                            : PLATFORM_PIN_OK;
    atomic_store_explicit(&w->pin_status, pin, memory_order_release);
    if (pin == PLATFORM_PIN_FAILED) return;   /* stress_start() desfaz tudo */

    duty_t duty;
    duty.fim_janela = platform_monotonic_ns() + DUTY_WINDOW_NS;
    duty.alvo_cpu = platform_thread_cpu_ns()
                  + DUTY_WINDOW_NS * (uint64_t)w->load_pct / 100ull;

    while (atomic_load_explicit(&g_running, memory_order_relaxed)) {
        for (int i = 0; i < BATCH; i++) {
            x = sqrt(x * 1.0000001 + 1.0);
            x = sin(x) + cos(x) * 1.5;
            /* Reenquadra x (evita subnormais/NaN) com a mesma constante em
               todas as threads. */
            if (x > 1e6 || x < 1e-6 || x != x) x = 1.0;
        }
        sink += x;

        uint64_t cpu = platform_thread_cpu_ns();
        atomic_store_explicit(&w->cpu_ns, cpu, memory_order_relaxed);
        atomic_fetch_add_explicit(&w->iterations, (uint_fast64_t)BATCH,
                                  memory_order_relaxed);

        duty_cycle_pause(w, &duty, cpu);
    }
    (void)sink;
}

int stress_cpu_count(void) {
    return platform_cpu_count();
}

int stress_is_running(void) {
    return atomic_load(&g_running) ? 1 : 0;
}

/* Devolve a arena, alocando-a na primeira vez. So a thread de controle chama
   esta funcao; o store release garante que o leitor veja a arena inicializada. */
static worker_t *arena_obter(void) {
    worker_t *arena = atomic_load_explicit(&g_workers, memory_order_relaxed);
    if (arena != NULL) return arena;

    /* aligned_alloc exige size multiplo do alinhamento (64 == sizeof). */
    arena = (worker_t *)platform_aligned_alloc(
        WORKER_ALIGN, (size_t)STRESS_MAX_THREADS * sizeof(worker_t));
    if (arena == NULL) return NULL;

    /* Inicializa TODAS as posicoes: um leitor com n antigo pode indexar
       posicoes fora da geracao atual. */
    for (int i = 0; i < STRESS_MAX_THREADS; i++) {
        arena[i].load_pct = 100;
        arena[i].cpu = -1;
        atomic_init(&arena[i].pin_status, PIN_PENDENTE);
        atomic_init(&arena[i].iterations, 0);
        atomic_init(&arena[i].cpu_ns, 0);
    }
    atomic_store_explicit(&g_workers, arena, memory_order_release);
    return arena;
}

/* Espera as workers reportarem a afinidade. Devolve o indice da primeira que
   falhou (ou nao respondeu no prazo), ou -1. *suportada = 0 se o SO nao tem
   afinidade rigida. */
static int aguardar_afinidade(worker_t *arena, int n, int *suportada) {
    *suportada = 1;
    uint64_t prazo = platform_monotonic_ns()
                   + (uint64_t)PIN_TIMEOUT_MS * 1000000ull;
    for (int i = 0; i < n; i++) {
        int st;
        while ((st = atomic_load_explicit(&arena[i].pin_status,
                                          memory_order_acquire)) == PIN_PENDENTE) {
            if (platform_monotonic_ns() > prazo) return i;
            platform_sleep_ms(1);
        }
        if (st == PLATFORM_PIN_FAILED) return i;
        if (st == PLATFORM_PIN_UNSUPPORTED) *suportada = 0;
    }
    return -1;
}

/* Retira a geracao publicada apos um start que falhou. */
static void despublicar(void) {
    marcar_transicao();
    atomic_store_explicit(&g_n_threads, 0, memory_order_release);
    marcar_transicao();
}

int stress_start(int n_threads, const int *cpus, const int *loads,
                 int *afinidade) {
    if (n_threads < 1 || n_threads > STRESS_MAX_THREADS) return STRESS_ERR_ARGS;
    if (loads == NULL || afinidade == NULL) return STRESS_ERR_ARGS;
    int n_cpus = platform_cpu_count();
    for (int i = 0; i < n_threads; i++) {
        if (loads[i] < 1 || loads[i] > 100) return STRESS_ERR_ARGS;
        if (cpus != NULL && (cpus[i] < 0 || cpus[i] >= n_cpus)) {
            return STRESS_ERR_ARGS;
        }
    }
    if (atomic_load(&g_running)) return STRESS_ERR_RUNNING;

    worker_t *arena = arena_obter();
    if (arena == NULL) return STRESS_ERR_THREAD;

    platform_thread_t *threads = (platform_thread_t *)calloc(
        (size_t)n_threads, sizeof(platform_thread_t));
    if (threads == NULL) return STRESS_ERR_THREAD;

    /* No Windows a 1a leitura calibra o relogio de CPU; fazer aqui evita que
       todas as workers calibrem juntas. */
    (void)platform_thread_cpu_ns();

    marcar_transicao();                /* geracao impar: troca em curso */

    /* Enquanto a geracao nova nao esta pronta, o snapshot ve "motor inativo". */
    atomic_store_explicit(&g_n_threads, 0, memory_order_relaxed);

    /* Stores atomicos (nao atomic_init): o snapshot pode estar lendo. */
    for (int i = 0; i < n_threads; i++) {
        arena[i].load_pct = loads[i];
        arena[i].cpu = (cpus != NULL) ? cpus[i] : -1;
        atomic_store_explicit(&arena[i].pin_status, PIN_PENDENTE,
                              memory_order_relaxed);
        atomic_store_explicit(&arena[i].iterations, 0, memory_order_relaxed);
        atomic_store_explicit(&arena[i].cpu_ns, 0, memory_order_relaxed);
    }

    atomic_store_explicit(&g_start_ns, platform_monotonic_ns(),
                          memory_order_relaxed);
    atomic_store_explicit(&g_stop_ns, 0, memory_order_relaxed);
    g_threads = threads;
    atomic_store(&g_running, true);
    /* g_n_threads por ultimo, com release: "abre" o array para o snapshot. */
    atomic_store_explicit(&g_n_threads, n_threads, memory_order_release);

    marcar_transicao();                /* geracao par: estado publicado */

    for (int i = 0; i < n_threads; i++) {
        if (platform_thread_create(&g_threads[i], worker_main, &arena[i]) != 0) {
            /* Falha parcial: encerra as threads ja criadas. */
            atomic_store(&g_running, false);
            for (int j = 0; j < i; j++) platform_thread_join(g_threads[j]);
            despublicar();
            free(g_threads); g_threads = NULL;
            return STRESS_ERR_THREAD;
        }
    }

    int suportada = 1;
    if (cpus != NULL) {
        int falhou = aguardar_afinidade(arena, n_threads, &suportada);
        if (falhou >= 0) {
            /* Thread fora do nucleo pedido falsificaria o teste: desfaz tudo. */
            stress_stop();
            despublicar();
            *afinidade = cpus[falhou];
            return STRESS_ERR_AFFINITY;
        }
    }
    *afinidade = (cpus != NULL && suportada) ? 1 : 0;
    return STRESS_OK;
}

void stress_stop(void) {
    if (!atomic_load(&g_running)) return;

    /* g_stop_ns ANTES de g_running: senao um snapshot concorrente calcularia
       tempo decorrido == 0 e o Java dividiria por zero. */
    atomic_store_explicit(&g_stop_ns, platform_monotonic_ns(),
                          memory_order_relaxed);
    atomic_store(&g_running, false);

    int n = atomic_load_explicit(&g_n_threads, memory_order_relaxed);
    for (int i = 0; i < n; i++) {
        platform_thread_join(g_threads[i]);
    }
    free(g_threads);
    g_threads = NULL;
    /* g_n_threads e a arena permanecem: snapshot apos stop devolve os valores
       finais. */
}

int stress_snapshot(uint64_t *out, int cap) {
    if (out == NULL) return STRESS_ERR_BUFFER;

    /* Uma unica leitura de cada global, para locais. */
    unsigned g0 = atomic_load_explicit(&g_generation, memory_order_acquire);
    int n = atomic_load_explicit(&g_n_threads, memory_order_acquire);
    worker_t *w = atomic_load_explicit(&g_workers, memory_order_acquire);

    int necessario = STRESS_SNAPSHOT_SIZE(n);
    if (cap < necessario) return STRESS_ERR_BUFFER;

    /* Motor nunca iniciado, rearmado, ou start em curso (g0 impar). */
    if (n == 0 || w == NULL || (g0 & 1u) != 0u) {
        out[0] = 0;
        out[1] = 0;
        return STRESS_SNAPSHOT_SIZE(0);
    }

    uint64_t inicio = atomic_load_explicit(&g_start_ns, memory_order_relaxed);
    uint64_t fim = atomic_load(&g_running)
                 ? platform_monotonic_ns()
                 : atomic_load_explicit(&g_stop_ns, memory_order_relaxed);
    out[0] = (fim > inicio) ? (fim - inicio) : 0;
    out[1] = (uint64_t)n;

    for (int i = 0; i < n; i++) {
        out[2 + i * 2 + 0] =
            (uint64_t)atomic_load_explicit(&w[i].cpu_ns, memory_order_relaxed);
        out[2 + i * 2 + 1] =
            (uint64_t)atomic_load_explicit(&w[i].iterations, memory_order_relaxed);
    }

    /* A barreira impede que as leituras acima sejam reordenadas para depois da
       releitura da geracao; sem ela a validacao nao validaria nada. */
    atomic_thread_fence(memory_order_acquire);
    if (atomic_load_explicit(&g_generation, memory_order_relaxed) != g0) {
        out[0] = 0;
        out[1] = 0;
        return STRESS_SNAPSHOT_SIZE(0);
    }
    return necessario;
}
