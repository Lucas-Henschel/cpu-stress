# Guia: executando no Windows

Passo a passo para compilar e abrir o projeto no Windows 10/11. Leva uns 15
minutos na primeira vez, quase todo em downloads. Depois disso, um único
comando compila e executa.

> Se você já tem JDK 17+, CMake 3.21+ e o Visual Studio 2022 17.5+ com a carga
> *Desenvolvimento para desktop com C++*, pule para o [passo 4](#4-executar).

## 1. Instalar o JDK (17 ou superior)

Precisa ser o **JDK**, não só o JRE: o projeto usa o `javac` e os cabeçalhos
JNI. No PowerShell:

```powershell
winget install EclipseAdoptium.Temurin.21.JDK
```

Se preferir o instalador gráfico, baixe o Temurin em
<https://adoptium.net/> e, na tela *Custom Setup*, deixe marcadas as opções
**Add to PATH** e **Set JAVA_HOME variable**.

**Feche e abra o terminal** e confira no powershell:

```powershell
java -version
javac -version
```

Os dois devem mostrar a versão 17 ou maior.

## 2. Instalar o Visual Studio 2022 (compilador C)

O CMake sozinho não compila nada: o compilador C vem do Visual Studio. A
versão precisa ser a **17.5 ou superior** (as anteriores não trazem o
`<stdatomic.h>`).No powershell, rode:

```powershell
winget install Microsoft.VisualStudio.2022.Community --override "--add Microsoft.VisualStudio.Workload.NativeDesktop --includeRecommended --passive"
```

Após instalado, ao abrir o Visual Studio 2022, selecione pra baixar a opção de Desenvolvimento para desktop com C++.
 Se já tem o Visual Studio, abra o *Visual Studio Installer*, clique em
**Modificar** e marque **Desenvolvimento para desktop com C++**. Use
**Atualizar** se a versão for anterior à 17.5. O download é grande (vários GB).

Não é preciso abrir o Visual Studio nem usar o "Developer Command Prompt":
o CMake encontra o compilador sozinho.

## 3. Instalar o CMake (3.21 ou superior) no Powershell, execute:

```powershell
winget install Kitware.CMake
```

Ou pelo instalador de <https://cmake.org/download/>, marcando **Add CMake to
the system PATH**. Feche e abra o terminal do powershell e confira:

```powershell
cmake --version
```

## 4. Executar

Abra o PowerShell (ou o `cmd`) na pasta raíz do projeto e rode:

```powershell
.\scripts\run.bat
```

Na primeira vez o script configura e compila a biblioteca nativa e as classes
Java; pode levar um ou dois minutos e não imprime nada enquanto isso. Em
seguida abre a janela do dashboard. Nas próximas vezes só recompila o que
mudou.

No dashboard, escolha os núcleos, o modo de estresse, a carga e (opcional) a
duração, e clique em **Iniciar teste**. Para conferir, abra o Gerenciador de
Tarefas, aba **Desempenho › CPU**, e clique com o botão direito no gráfico
para ver **Processadores lógicos**.

### Modo console

```powershell
.\scripts\run.bat --console
.\scripts\run.bat --console --load=50
.\scripts\run.bat --console --threads=40 --duration=10s
.\scripts\run.bat --console "--cores=0,2" "--load=80,30"
```

No **PowerShell**, argumentos com vírgula precisam de aspas, como no último
exemplo (no `cmd` não precisa). Os argumentos estão descritos no
[README](../README.md#modo-console). **Ctrl+C** encerra o teste.

Para a saída aparecer com acentos e as barras de progresso corretas, prefira o
**Windows Terminal**.

## Problemas comuns

| Sintoma | Causa provável e solução |
|---|---|
| `'cmake' não é reconhecido` / `java` ou `javac` não reconhecido | O programa não está no `PATH`, ou o terminal foi aberto antes da instalação. Feche e abra o terminal; se persistir, reinstale marcando a opção de PATH. |
| Erro procurando `nmake` ou `CMAKE_C_COMPILER not found` | O CMake não achou o Visual Studio. Confira o passo 2 (carga *Desenvolvimento para desktop com C++*) e apague a pasta `build`. |
| `C atomic support is not enabled` ou `stdatomic.h` não encontrado | Visual Studio anterior à 17.5. Atualize pelo Visual Studio Installer e apague a pasta `build`. |
| `jni.h` não existe / `Nao foi possivel localizar o JDK` | Há só o JRE instalado, ou o `JAVA_HOME` aponta para outro lugar. Instale o JDK e defina `JAVA_HOME` com a pasta que contém `include\jni.h`. |
| `UnsatisfiedLinkError` ao abrir | A biblioteca nativa não foi compilada. Veja `build\last-build.log` e apague a pasta `build` para recompilar. |
| Mudei de JDK ou de Visual Studio e deu erro | O `build` guarda as versões antigas. Apague a pasta `build` e rode de novo. |
| A janela não abre e nada aparece | O script só mostra o log se a compilação falhar. Rode `java -version` e veja `build\last-build.log`. |

Para recomeçar do zero: `rmdir /s /q build` e rode `.\scripts\run.bat` de novo.
