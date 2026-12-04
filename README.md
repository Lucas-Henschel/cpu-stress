# Estressador de CPU multiplataforma — C + JNI + Java

Trabalho de Sistemas Operacionais (FURB). Satura a CPU com múltiplas threads
nativas: o motor de processamento é em C, a visualização em tempo real é em
Java (dashboard Swing ou console), e os dois se integram via JNI.

## Como executar

Siga o guia do seu sistema (instalação das ferramentas e passo a passo):

| Sistema | Guia | Comando |
|---|---|---|
| Windows | [docs/windows.md](docs/windows.md) | `.\scripts\run.bat` |
| Linux | [docs/linux.md](docs/linux.md) | `./scripts/run.sh` |
| macOS | [docs/macos.md](docs/macos.md) | `./scripts/run.sh` |

**Requisitos:** JDK 17+ (completo, com `javac`), CMake 3.15+ (3.21+ no
Windows) e um compilador C11 com `<stdatomic.h>` (GCC/Clang, ou Visual Studio
2022 17.5+ no Windows).

Um único comando compila e executa; não é preciso rodar o CMake antes. Se a
compilação falhar, o script mostra o erro e sai com código 1. Sem argumentos
abre o dashboard gráfico; com `--console`, roda no terminal.

## Dashboard

Escolha os núcleos, o modo, a carga (1–100%) e, opcionalmente, a duração.

| Modo | Núcleos estressados |
|---|---|
| **Todos** | todos os selecionados |
| **Pares** / **Ímpares** | só os índices lógicos pares / ímpares |
| **Circular** | um por vez, em ciclo, trocando a cada segundo |
| **Escalonado** | começa com um e acrescenta mais um a cada segundo, até todos |
| **Carga oscilante** | todos, alternando a cada segundo entre a carga configurada e 1/4 dela |
| **Aleatório** | um por vez, sorteado a cada segundo, sem repetir o atual |

O motor nativo não muda núcleos nem carga em execução, então os modos
dinâmicos reiniciam o motor a cada troca (o tempo total continua; as métricas
por núcleo recomeçam).

## Modo console

| Argumento | Padrão | Efeito |
|---|---|---|
| `--threads=N` | nº de núcleos lógicos | Threads criadas (1–1024). Acima do nº de núcleos é permitido, para demonstrar *oversubscription* |
| `--cores=LISTA` | — | Núcleos a estressar, uma thread fixada em cada (`0,2,4-6`). Não combina com `--threads` |
| `--load=P` ou `P1,P2,…` | 100 | Carga alvo em %, 1–100. Um valor vale para todas; uma lista dá um valor por thread |
| `--duration=Ns` | até Ctrl+C | Parada automática após N segundos |

Argumento inválido imprime o erro e o uso, e sai com código 2.

```bash
./scripts/run.sh --console                              # satura todos os núcleos
./scripts/run.sh --console --load=50                    # CPU em ~50%
./scripts/run.sh --console --threads=40 --duration=10s  # oversubscription por 10s
./scripts/run.sh --console --cores=0,2 --load=80,30     # núcleo 0 a 80%, núcleo 2 a 30%
```

No PowerShell, coloque entre aspas os argumentos com vírgula:
`.\scripts\run.bat --console "--cores=0,2" "--load=80,30"`.

A numeração dos núcleos é a dos núcleos **lógicos** do SO, a mesma do
Gerenciador de Tarefas (Windows) e do `htop` (Linux). Se o SO recusar fixar
uma thread em um núcleo, o programa encerra com código 1.

## Como funciona

**Carga alvo.** A cada janela de 100 ms, cada thread gasta a sua cota de
tempo de CPU e dorme o resto; o excedente é descontado da janela seguinte,
então o erro não se acumula. Medido no Linux com uma thread fixada, o resultado
fica a menos de 1 ponto percentual do alvo (por exemplo 50% → 49,8%; 100% →
99,9%). O alvo vale para a thread, não para o núcleo: o Gerenciador de Tarefas
também conta outros programas.

**Divisão da medição.** O C mede o tempo de CPU por thread e as iterações de
cada worker, devolvendo só contadores brutos. O Java calcula o delta e o
percentual (`StressStats.delta`) e lê a carga global do sistema pelo
`OperatingSystemMXBean`.

**Encerramento.** Um *shutdown hook* chama `CpuStress.stop()`, para que o
Ctrl+C não deixe threads nativas consumindo a CPU. Um `AtomicBoolean` garante
que o encerramento aconteça uma única vez.

## Estrutura

```
native/                       camada C
  platform.h, platform_posix.c, platform_win.c   contrato com o SO (Linux/macOS e Windows)
  stress_engine.c               motor: threads, loop de trabalho, duty cycle
  jni_bridge.c                  tradução de tipos C <-> Java

java/br/furb/so/stress/       camada Java
  Main.java, LaunchMode.java    entrada e escolha entre GUI e console
  jni/CpuStress.java            métodos native (espelha jni_bridge.c)
  metrics/, cli/, ui/           cálculo das métricas, argumentos e renderer do console
  gui/                          dashboard Swing (view, controller, model)

docs/                        passo a passo por sistema
test/java/                    testes, executados pelo CTest
```

Os nomes das funções em `jni_bridge.c` derivam do pacote e do nome de
`CpuStress`: renomear ou mover a classe quebra a ligação em tempo de execução
sem o `javac` avisar.
