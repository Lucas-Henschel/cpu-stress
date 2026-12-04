# Guia: executando no Linux

Passo a passo para compilar e abrir o projeto no Linux. O exemplo usa
Debian/Ubuntu; os outros sistemas estão na tabela do passo 1.

## 1. Instalar as dependências

Você precisa de: **JDK 17+** (o JDK completo, não só o JRE), **CMake 3.15+**,
**GCC** e o `make`.

| Distribuição | Comando |
|---|---|
| Debian / Ubuntu | `sudo apt install cmake build-essential openjdk-17-jdk` |
| Fedora | `sudo dnf install cmake gcc make java-17-openjdk-devel` |
| Arch | `sudo pacman -S cmake base-devel jdk17-openjdk` |

Confira:

```bash
cmake --version
javac -version
gcc --version
```

Distribuições antigas (Ubuntu 20.04, por exemplo) trazem CMake abaixo do
mínimo. Nesse caso use o instalador de <https://cmake.org/download/> ou o
[repositório APT da Kitware](https://apt.kitware.com/).

## 2. Executar

Na pasta do projeto:

```bash
./scripts/run.sh
```

Se aparecer `Permission denied`, rode `chmod +x scripts/run.sh` uma vez.

Na primeira vez o script configura e compila a biblioteca nativa e as classes
Java (um ou dois minutos, sem imprimir nada) e depois abre o dashboard. Nas
seguintes só recompila o que mudou.

A interface gráfica precisa de uma sessão com ambiente de janelas (X11 ou
Wayland). Em um servidor sem tela, ou por SSH sem encaminhamento gráfico, use
o modo console.

### Modo console

```bash
./scripts/run.sh --console
./scripts/run.sh --console --load=50
./scripts/run.sh --console --threads=40 --duration=10s
./scripts/run.sh --console --cores=0,2 --load=80,30
```

Os argumentos estão descritos no
[README](../README.md#modo-console). **Ctrl+C** encerra o teste.
Para conferir o resultado, abra o `htop` em outro terminal: a numeração dos
núcleos é a mesma.

## Problemas comuns

| Sintoma | Causa provável e solução |
|---|---|
| `cmake: command not found` | CMake não instalado (passo 1). |
| `Could NOT find Java` ou `jni.h` não existe | Está instalado só o JRE. Instale o pacote `-jdk` / `-devel` e, se precisar, defina `JAVA_HOME` com a pasta que contém `include/jni.h`. |
| `CMake 3.xx or higher is required` | CMake antigo. Veja a nota do passo 1. |
| `UnsatisfiedLinkError` | A biblioteca nativa não foi compilada. Veja `build/last-build.log` e apague a pasta `build` para recompilar. |
| `HeadlessException` ou a janela não abre | Sem ambiente gráfico. Use `--console`. |
| `--cores` encerra com erro de núcleo recusado | O núcleo está offline ou fora do conjunto permitido ao processo (container com cgroups, por exemplo). Escolha outro. |

Para recomeçar do zero: `rm -rf build` e rode `./scripts/run.sh` de novo.
