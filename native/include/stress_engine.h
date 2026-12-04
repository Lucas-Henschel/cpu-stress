#ifndef STRESS_ENGINE_H
#define STRESS_ENGINE_H

#include <stdint.h>

#define STRESS_OK           0
#define STRESS_ERR_ARGS    (-1)
#define STRESS_ERR_RUNNING (-2)
#define STRESS_ERR_THREAD  (-3)
#define STRESS_ERR_BUFFER  (-4)
#define STRESS_ERR_AFFINITY (-5)

#define STRESS_MAX_THREADS 1024

/* Posicoes necessarias no buffer de snapshot para n threads. */
#define STRESS_SNAPSHOT_SIZE(n) (2 + 2 * (n))

/*
 * O QUE O MOTOR GARANTE
 *
 *   stress_snapshot() pode ser chamada por OUTRA thread, a qualquer momento:
 *   durante a execucao em regime, concorrentemente com stress_stop(), e
 *   concorrentemente com stress_start(). E exatamente o uso do lado Java: a
 *   thread principal chama start/stop (inclusive pelo shutdown hook) enquanto a
 *   thread de amostragem chama snapshot a cada 1 s.
 */

/* Inicia o teste com n_threads em [1, 1024].

   loads[i]  carga alvo da thread i, em [1, 100]. Obrigatorio.
   cpus[i]   nucleo logico em que a thread i deve ser fixada, em
             [0, stress_cpu_count() - 1]; NULL deixa o escalonador decidir. */
int stress_start(int n_threads, const int *cpus, const int *loads,
                 int *afinidade);

/* Sinaliza parada e aguarda todas as threads (join). Idempotente. */
void stress_stop(void);

/* Preenche `out` com o snapshot. Layout:
     out[0]           = tempo real decorrido desde stress_start, em ns
     out[1]           = numero de threads
     out[2 + i*2 + 0] = tempo de CPU acumulado da thread i, em ns
     out[2 + i*2 + 1] = iteracoes acumuladas da thread i
   Retorna a quantidade de posicoes preenchidas, ou STRESS_ERR_BUFFER
   se `cap` for insuficiente (nesse caso nada e escrito em `out`).
*/
int stress_snapshot(uint64_t *out, int cap);

int stress_cpu_count(void);
int stress_is_running(void);

#endif /* STRESS_ENGINE_H */
