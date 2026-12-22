# Como fazer uma release

O identificador da app é **`com.toshgate.filebrowser`** (em `gradle.properties`). Depois da primeira publicação não pode mudar.

## 1. Chave de assinatura

A partir da 1.3.0 a app é assinada com a chave ToshGate que já existe (certificado `CN=ToshGate`, SHA-256 `58:97:DE:E9:…:B7:03`). **Não cries outra chave:** um APK assinado com uma chave diferente não instala por cima da versão anterior.

Para compilar releases no teu computador, põe o ficheiro da chave na raiz do projecto e cria um `keystore.properties` a partir do `keystore.properties.example` (o `storeFile` é relativo à raiz). Nenhum destes ficheiros vai para o Git (estão no `.gitignore`).

> **Guarda a chave e as palavras-passe fora do projecto** (gestor de palavras-passe, cópia de segurança). Sem elas não é possível publicar actualizações que instalem por cima.

## 2. Secrets do GitHub (uma só vez)

Em *Settings → Secrets and variables → Actions → New repository secret*, cria:

| Secret | Valor |
|---|---|
| `KEYSTORE_BASE64` | o `.jks` codificado em base64 (ver abaixo) |
| `KEYSTORE_PASSWORD` | palavra-passe do keystore |
| `KEY_ALIAS` | o alias da chave |
| `KEY_PASSWORD` | palavra-passe da chave |

Para obter o base64 no Windows (PowerShell, copia para a área de transferência):

```powershell
[Convert]::ToBase64String([IO.File]::ReadAllBytes("caminho\para\a\chave")) | Set-Clipboard
```

Em macOS/Linux: `base64 -w0 caminho/para/a/chave` (no macOS, sem `-w0`).

## 3. Preparar a versão

1. Em `gradle.properties`, sobe `APP_VERSION_CODE` em 1 e muda `APP_VERSION_NAME` (ex.: `1.0.1`).
2. Acrescenta a versão ao `CHANGELOG.md`.
3. Cria as notas da release em `.github/release-notes/v1.0.1.md`. É o texto que aparece na página da release; usa `v1.0.0.md` como modelo.
4. Testa o build release no telemóvel (o R8 só actua neste build, por isso testar o debug não chega):

   ```
   gradlew installRelease
   ```

   Verifica pelo menos: login, abrir pastas, miniaturas, upload de um ficheiro e de uma pasta, pausa/retoma, download de ficheiro e de pasta, mudar o nome, apagar, fechar a app a meio de um upload e voltar.

## 4. Publicar no GitHub

**Release manual** (como foram publicadas até agora):

1. Compila e assina o APK (`gradlew assembleRelease`) e muda-lhe o nome para `Filebrowser.on.Android.vX.Y.Z.apk`.
2. Em *Releases → Draft a new release*, cria a tag `vX.Y.Z` a partir do `main`, dá-lhe o título `File Browser on Android vX.Y.Z`, cola o texto de `.github/release-notes/vX.Y.Z.md` e anexa o APK e o `SHA256SUMS.txt`.

**Release automática** (opcional, precisa dos secrets do passo 2): depois de criar a tag (por exemplo com `git tag v1.3.1` e `git push origin main v1.3.1`), vai a *Actions → Release → Run workflow* e escolhe a tag em *Use workflow from → Tags*. O workflow não corre sozinho com as tags, para não falhar nas releases manuais.

O workflow `Release` compila, assina e cria a release com `Filebrowser.on.Android.v1.3.1.apk` e `SHA256SUMS.txt`. O `.aab` (para a Play Store) e o `mapping.txt` (para ler crashes, porque o código release está ofuscado) ficam como artefactos privados da execução, durante 90 dias.

O workflow falha de propósito se a tag não corresponder ao `APP_VERSION_NAME`, se faltarem as notas da release ou se faltarem os secrets.

## 5. Play Store (opcional)

- **Ícone** 512×512: `app/src/main/ic_launcher-playstore.png`.
- **Imagem de destaque** 1024×500 e pelo menos 2 **capturas de ecrã**.
- **Política de privacidade**: completa `PRIVACY.md` (data e contacto) e publica-a num URL público. A Play exige-a porque a app trata credenciais.
- **Segurança dos dados**: a app não recolhe dados para o programador; as credenciais ficam no dispositivo e vão só para o servidor do utilizador, cifradas em trânsito.
- **Contas pessoais novas** têm de fazer primeiro um teste fechado (actualmente 12 testadores durante 14 dias).
- **Target SDK**: desde 31/08/2026 apps novas e actualizações têm de ter `targetSdk` 36. O projecto já está em 36.
