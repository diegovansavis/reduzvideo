# ReduzVídeo

App Android (Kotlin) para comprimir e converter vídeo, sem anúncio.
Deixa o arquivo bem menor mantendo a qualidade — usa **ffmpeg com libx264**
embutido no app, então funciona igual no celular fraco.

## O que faz

- Escolhe qualquer vídeo da galeria/arquivos (SAF).
- Comprime em 1 toque: teto de 720p, H.264 (libx264) e áudio AAC.
- Mostra o tamanho antes e depois (costuma ficar 60–90% menor).
- Salva onde quiser ou compartilha direto (WhatsApp etc.).
- Tutorial de primeira abertura, log de erros copiável.
- Atualização automática: avisa por notificação e bloqueia com
  "Atualizar agora" quando sai versão nova — sem botão "Depois".
- Android 8+ (API 26+), 32 e 64 bits cobertos (arm64-v8a e x86_64).

## Como o ffmpeg roda

O binário ffmpeg vai dentro do APK como biblioteca nativa
(`lib/<abi>/libffmpeg.so` + `libc++_shared.so`), porque o Android só
deixa **executar** binário a partir do diretório de bibliotecas nativas
(filesDir é bloqueado desde o Android 10). Em tempo de execução o app
chama o ffmpeg via `ProcessBuilder` com `LD_LIBRARY_PATH` apontando
para a pasta das libs.

## Build (manual, sem Gradle)

Requer JDK 17, Android SDK (build-tools 34, platform android-34),
Kotlin em `/c/Android` e Node.js:

```bash
cd android
bash build.sh
```

Saída: `web/ReduzVideo.apk` e `your_files/ReduzVideo.apk`.
A keystore `reduzvideo.keystore` e `.keystore-pass` são locais e
**nunca** sobem pro Git (ver `.gitignore`).

## Publicar na Cloudflare

```bash
node deploy.mjs
```

Sobe `web/` (APK + `version.json`) para o Worker `reduzvideo` em
`reduzvideo.diegovansaviscabal.workers.dev`. O app confere
`/version.json` a cada minuto.

## Estrutura

```
android/
  AndroidManifest.xml
  build.sh          # build manual: aapt2 → javac → kotlinc → R8 → assinar
  addzip.js         # empacota lib/*.so com nomes '/' (jar/aapt2 no Windows usam '\')
  bin/              # ffmpeg + libc++ por ABI (fonte dos .so do APK)
  src/com/reduzvideo/app/
    MainActivity.kt     # UI executiva, SAF, salvar/compartilhar, log, update
    VideoCompressor.kt  # roda o ffmpeg e parseia progresso
    UpdateService.kt    # vigia version.json a cada 1 min
    ApkFileProvider.kt  # FileProvider p/ instalar update e compartilhar
    AppLog.kt           # log de erros local e copiável
    BootReceiver.kt     # religa o vigia de update no boot
web/
  ReduzVideo.apk
  version.json
worker.js           # Worker mínimo: serve os assets
```
