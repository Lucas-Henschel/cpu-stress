# Guia: executando no macOS

Passo a passo para compilar e abrir o projeto no macOS (Intel ou Apple
Silicon).

## 1. Instalar as dependências

Você precisa de: ferramentas de linha de comando da Apple (compilador C),
**CMake 3.15+** e **JDK 17+**.

```bash
xcode-select --install
brew install cmake
brew install --cask temurin
```

O primeiro comando abre um instalador da Apple; se as ferramentas já estiverem
instaladas, ele avisa e você pode seguir. Os outros dois usam o
[Homebrew](https://brew.sh/). Sem ele, baixe o CMake em
<https://cmake.org/download/> e o JDK (Temurin) em <https://adoptium.net/>.

Feche e abra o terminal e confira:

```bash
cmake --version
javac -version
cc --version
```

Se instalou o JDK com `brew install openjdk` (em vez do `temurin`), ele não
fica visível ao sistema sozinho. Rode:

```bash
sudo ln -sfn "$(brew --prefix openjdk)/libexec/openjdk.jdk" /Library/Java/JavaVirtualMachines/openjdk.jdk
```

## 2. Executar

Na pasta do projeto:

```bash
./scripts/run.sh
```

Se aparecer `Permission denied`, rode `chmod +x scripts/run.sh` uma vez.

Na primeira vez o script configura e compila a biblioteca nativa e as classes
Java (um ou dois minutos, sem imprimir nada) e depois abre o dashboard. Nas
seguintes só recompila o que mudou.

### Modo console

```bash
./scripts/run.sh --console
./scripts/run.sh --console --load=50
./scripts/run.sh --console --threads=40 --duration=10s
./scripts/run.sh --console --cores=0,2 --load=80,30
```

Os argumentos estão descritos no
[README](../README.md#modo-console). **Ctrl+C** encerra o teste.
Para conferir, abra o **Monitor de Atividade** e use **Janela › Histórico da
CPU**.

## Problemas comuns

| Sintoma | Causa provável e solução |
|---|---|
| `cmake: command not found` | CMake não instalado, ou terminal aberto antes da instalação. |
| `Could NOT find Java` ou `jni.h` não existe | Só há o JRE, ou o JDK do Homebrew não foi ligado ao sistema (ver passo 1). |
| `no developer tools were found` | Rode `xcode-select --install`. |
| `UnsatisfiedLinkError` | A biblioteca nativa não foi compilada. Veja `build/last-build.log` e apague a pasta `build` para recompilar. |

Para recomeçar do zero: `rm -rf build` e rode `./scripts/run.sh` de novo.
