# Build unsigned e preparação para assinatura manual

## Toolchain fixada

- JDK 21 (bytecode Java/Kotlin alinhado em JVM 17 após PR #15 / issue #14).
- Gradle 8.13 (via `./gradlew`).
- Android Gradle Plugin `8.11.1`, Kotlin `2.2.21`, KSP `2.2.21-2.0.4`.
- Android SDK `platforms;android-36` e `build-tools;35.0.0`.
- `minSdk = 23`, `targetSdk = 36`, `compileSdk = 36`.

Defina `ANDROID_HOME` apontando para o SDK local (ou use `local.properties` com `sdk.dir`, que não é versionado).

## Build debug sem assinatura

O build type `debug` usa `signingConfig = null` para não gerar `~/.android/debug.keystore` durante desenvolvimento e CI.

```sh
./gradlew --no-daemon --max-workers=1 :app:testDebugUnitTest
./gradlew --no-daemon --max-workers=1 :app:lintDebug
./gradlew --no-daemon --max-workers=1 :app:assembleDebug
```

O artefato gerado é:

```text
app/build/outputs/apk/debug/app-debug-unsigned.apk
```

Verificação de ausência de assinatura:

```sh
test ! -e "$HOME/.android/debug.keystore"
unzip -t app/build/outputs/apk/debug/app-debug-unsigned.apk >/dev/null
! "$ANDROID_HOME/build-tools/35.0.0/apksigner" verify app/build/outputs/apk/debug/app-debug-unsigned.apk >/dev/null 2>&1
```

## Assinatura manual futura (sem criar chaves no repositório)

Este projeto **não** cria keystores, credenciais nem releases automáticas. Para gerar um build distribuível manualmente, o mantenedor deve fornecer sua própria keystore externa ao repositório (ex.: via variáveis de ambiente locais não commitadas):

- `PEREGRINUS_KEYSTORE_PATH` (caminho externo ao repo)
- `PEREGRINUS_KEYSTORE_PASSWORD`
- `PEREGRINUS_KEY_ALIAS`
- `PEREGRINUS_KEY_PASSWORD`

`.gitignore` já bloqueia `*.jks`, `*.keystore`, `*.apk`, `*.aab`, `.env`, `.env.*`, `local.properties` e `/private-data/`. Nunca commite chaves ou senhas.
