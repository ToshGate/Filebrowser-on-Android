<h1 align="center">File Browser para Android</h1>

<p align="center">
  <a href="https://github.com/ToshGate/Filebrowser-on-Android/releases/latest"><img alt="Versão" src="https://img.shields.io/badge/vers%C3%A3o-1.3.0-blue"></a>
  <a href="#requisitos"><img alt="Android" src="https://img.shields.io/badge/Android-8.0%2B-3DDC84"></a>
  <a href="LICENSE"><img alt="Licença" src="https://img.shields.io/badge/licen%C3%A7a-MIT-lightgrey"></a>
  <a href="#desenvolvimento-com-ia"><img alt="Desenvolvido com IA" src="https://img.shields.io/badge/desenvolvido%20com-IA-orange"></a>
</p>

Cliente Android nativo para servidores [File Browser](https://github.com/filebrowser/filebrowser): navegar, enviar e descarregar ficheiros no teu servidor a partir do telemóvel.

> Esta app não é oficial nem está associada ao projecto File Browser.

## Capturas de ecrã

<p align="center">
  <img src="docs/screenshots/ficheiros.png" width="200" alt="Lista de ficheiros com o progresso dos envios">
  <img src="docs/screenshots/fotografias.png" width="200" alt="Pasta com miniaturas de imagens">
  <img src="docs/screenshots/seleccao.png" width="200" alt="Selecção múltipla">
  <img src="docs/screenshots/copiar.png" width="200" alt="Escolher a pasta de destino ao copiar">
</p>

<p align="center">
  <img src="docs/screenshots/transferencias.png" width="200" alt="Painel de transferências">
  <img src="docs/screenshots/servidores.png" width="200" alt="Vários servidores guardados">
  <img src="docs/screenshots/editor.png" width="200" alt="Editor de servidor com aviso de ligação sem cifra">
  <img src="docs/screenshots/ficheiros-escuro.png" width="200" alt="Tema escuro">
</p>

<p align="center"><sub>Os servidores, ficheiros e pastas mostrados são fictícios.</sub></p>

## Funcionalidades

- **Navegação** por pastas com caminho em chips, puxar para actualizar e ordenação por nome, tamanho ou data.
- **Miniaturas** de imagens e ícones por tipo de ficheiro.
- **Uploads** de ficheiros e de pastas inteiras pelo protocolo TUS, em blocos de 10 MiB, com pausa, retoma e continuação depois de falhas de rede ou de fechar a app.
- **Downloads** de ficheiros (com retoma), de pastas (mantendo a estrutura) ou de pastas como ZIP.
- **Gestão**: criar pastas, copiar, mover, mudar o nome, apagar.
- **Selecção múltipla**: descarregar (também como um único ZIP), copiar, mover e apagar vários itens de uma vez.
- **Vários servidores** guardados, com mudança rápida entre eles; as transferências de cada servidor continuam em segundo plano.
- **HTTPS e HTTP**: servidores na Internet ou na rede local (`http://`, com aviso de ligação sem cifra).
- **Sessão persistente** opcional por servidor: palavra-passe cifrada com o Android Keystore e renovação automática do token.
- **Bloqueio com impressão digital**, rosto ou PIN do telemóvel.
- **Material 3**, com cores dinâmicas e ícone temático.

## Requisitos

- Android 8.0 (API 26) ou mais recente.
- Servidor File Browser acessível por HTTPS ou HTTP.

## Instalação

Descarrega o `Filebrowser.on.Android.v1.3.0.apk` da [página de releases](https://github.com/ToshGate/Filebrowser-on-Android/releases/latest) e abre-o no telemóvel. Cada release inclui um `SHA256SUMS.txt` para verificares o ficheiro.

> **Quem tem a v1.0.0:** a partir da 1.3.0 o APK é assinado com outra chave. Desinstala a 1.0.0 antes de instalar a versão nova; isso apaga os servidores guardados e a fila de transferências.

## Limitações

- Copiar e mover funcionam só dentro do mesmo servidor (a API do File Browser não copia entre servidores).
- Copiar ou mover uma pasta grande é um único pedido ao servidor: a app espera até 30 minutos pela resposta.
- Num ZIP gerado pelo servidor o tamanho só se conhece no fim, e uma interrupção obriga a recomeçar.
- Retomar downloads exige que o destino no telemóvel aceite escrita a partir do meio do ficheiro; alguns serviços na nuvem não aceitam, e nesses o ficheiro recomeça.
- Para `https://` são aceites só certificados reconhecidos pelo Android (certificados auto-assinados não).
- Não é possível escolher a raiz do armazenamento interno nem a pasta `Download` em si para carregar uma pasta (restrição do Android 11+).

## Compilar

Requer o Android Studio (com o JDK 17 incluído) e a plataforma Android 36.

```
git clone https://github.com/ToshGate/Filebrowser-on-Android.git
cd Filebrowser-on-Android
./gradlew assembleDebug        # Windows: gradlew assembleDebug
```

O APK fica em `app/build/outputs/apk/debug/`. O `local.properties` (caminho do Android SDK) é criado automaticamente no primeiro build.

O build debug instala-se como "File Browser (debug)" (`com.toshgate.filebrowser.debug`), ao lado da versão release.

## Estrutura

```
app/src/main/java/com/toshgate/filebrowser/
├── AppGraph.kt          dependências partilhadas entre a UI e os workers
├── data/                API, servidores guardados, credenciais cifradas, ligação por servidor
├── security/            bloqueio da app com impressão digital
├── upload/              cliente TUS, fila de uploads, worker, leitura de pastas
├── download/            cliente de downloads (/api/raw), fila e worker
├── transfer/            estado e persistência comuns a uploads e downloads
└── ui/                  ecrãs Compose (ui/components: peças reutilizáveis)
```

## Releases

O processo de release (chave de assinatura, versões, workflow opcional do GitHub Actions) está em [RELEASE.md](RELEASE.md). Histórico de alterações em [CHANGELOG.md](CHANGELOG.md).

## Desenvolvimento com IA

🤖 Esta app foi desenvolvida com recurso a inteligência artificial (código com o Claude, da Anthropic; ícone com o Gemini, da Google). Foi testada num dispositivo real, mas pode conter erros — reporte-os em [Issues](https://github.com/ToshGate/Filebrowser-on-Android/issues).

## Privacidade

A app não recolhe dados. Os servidores e as credenciais ficam guardados só no dispositivo e cada palavra-passe é enviada apenas para o seu servidor. Com `http://` a ligação não é cifrada; usa-o só na rede local ou numa VPN. Ver [PRIVACY.md](PRIVACY.md).

## Licença

Distribuído sob a licença MIT. Ver [LICENSE](LICENSE).

## Créditos

- [File Browser](https://github.com/filebrowser/filebrowser), o servidor para o qual esta app foi feita.
- O robot Android é reproduzido ou modificado a partir de trabalho criado e partilhado pela Google, usado de acordo com a licença [Creative Commons 3.0 Attribution](https://creativecommons.org/licenses/by/3.0/).
- Bibliotecas de código aberto sob a licença Apache 2.0: AndroidX e Jetpack Compose, Kotlin e kotlinx.coroutines, Retrofit, OkHttp, Gson e Coil.
