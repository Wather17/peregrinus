# Build unsigned e preparação para assinatura manual

## Toolchain fixada (conferida no repositório)

- **JDK:** 21 (source/target Java e Kotlin `jvmTarget` em JVM 17).
- **Gradle:** `8.13` (`gradle/wrapper/gradle-wrapper.properties`, via `./gradlew`).
- **Plugins:** AGP `8.11.1`, Kotlin `2.2.21`, KSP `2.2.21-2.0.4` (`gradle/libs.versions.toml`).
- **SDK:** `platforms;android-36` e `build-tools;35.0.0`.
- **App (`app/build.gradle.kts`):** `applicationId = "org.peregrinus.app"`, `minSdk = 23`, `targetSdk = 36`, `compileSdk = 36`, `versionCode = 1`, `versionName = "0.1.0"`.
- **Desugaring:** `com.android.tools:desugar_jdk_libs:2.1.5` habilitado (`isCoreLibraryDesugaringEnabled = true`).

Defina `ANDROID_HOME` apontando para o SDK local (ou use `local.properties` com `sdk.dir`, não versionado).

## Build debug sem assinatura

O build type `debug` usa `signingConfig = null` para evitar criar `~/.android/debug.keystore` durante desenvolvimento e CI.

```sh
./gradlew --no-daemon --max-workers=1 :app:testDebugUnitTest
./gradlew --no-daemon --max-workers=1 :app:lintDebug
./gradlew --no-daemon --max-workers=1 :app:assembleDebug
```

Artefato gerado:

```text
app/build/outputs/apk/debug/app-debug-unsigned.apk
```

Verificação de integridade e ausência de assinatura (mesma lógica de `.github/workflows/android-ci.yml`):

```sh
test ! -e "$HOME/.android/debug.keystore"
unzip -t app/build/outputs/apk/debug/app-debug-unsigned.apk >/dev/null
! "$ANDROID_HOME/build-tools/35.0.0/apksigner" verify app/build/outputs/apk/debug/app-debug-unsigned.apk >/dev/null 2>&1
! unzip -Z1 app/build/outputs/apk/debug/app-debug-unsigned.apk | grep -Eq '^META-INF/[^/]+\.(RSA|DSA|EC|SF|MF)$'
```

## Comandos da CI (`Android CI`)

Workflow em `.github/workflows/android-ci.yml` (`runs-on: ubuntu-latest`, Java 21 Temurin, SDK 36 / build-tools 35.0.0), com `concurrency` (cancela execuções antigas fora da `main`), caches Gradle/Maven somente leitura em PRs e retry de rede exclusivo da CI (`scripts/run-gradle-with-network-retry.sh`, até 3 tentativas em HTTP 429/timeout/reset):

1. `tests-and-coverage`: `python3 -m unittest discover -s tools/tests` e `:app:testDebugUnitTest :app:koverVerifyDebug :app:koverLogDebug` (gate global de 85% e verificador `scripts/verify_kover_core_data.py` para `data/` + `domain/` com piso de 80%).
2. `lint-and-debug-apk`: `test ! -e "$HOME/.android/debug.keystore"`, `:app:lintDebug :app:assembleDebug`, verificação de integridade e ausência de assinatura em `app/build/outputs/apk/debug/app-debug-unsigned.apk` e upload do artifact `peregrinus-debug-apk` por 7 dias.
3. `release-r8-check`: `:app:assembleRelease` sem assinatura, validando R8 (`isMinifyEnabled = true`) e resource shrinking (`isShrinkResources = true`) com `app/proguard-rules.pro`.
4. `build-and-test`: agregador que exige sucesso dos 3 jobs paralelos.

> **Ambiente remoto / Acer:** não execute builds Gradle pesados no notebook Acer. No sandbox remoto AGY (`devbox`), `repo.maven.apache.org` pode retornar `HTTP/2 429` para KSP; use o runner CI/Codex Cloud para o gate Android completo e nunca crie retries em loop no sandbox — `scripts/run-gradle-with-network-retry.sh` é exclusivo da CI.

## Assinatura manual futura (sem gerar chaves no repositório)

Este projeto **não** gera keystores, credenciais nem releases automáticas. Para instalar um build em dispositivo físico que exija APK assinado (ou preparar distribuição manual futura), o mantenedor deve usar sua própria keystore **fora** do repositório:

- `PEREGRINUS_KEYSTORE_PATH` (caminho externo ao repo)
- `PEREGRINUS_KEYSTORE_PASSWORD`
- `PEREGRINUS_KEY_ALIAS`
- `PEREGRINUS_KEY_PASSWORD`

Passos manuais seguros fora do Git (após obter o APK unsigned):

1. Opcionalmente alinhe o APK com `zipalign -p 4` (`build-tools/35.0.0/zipalign`) se aplicável ao fluxo de distribuição.
2. Assine externamente com `"$ANDROID_HOME/build-tools/35.0.0/apksigner" sign --ks "$PEREGRINUS_KEYSTORE_PATH" ...` e valide com `apksigner verify`.
3. Nunca versione o APK assinado, a keystore nem senhas.

`.gitignore` já bloqueia `*.jks`, `*.keystore`, `*.apk`, `*.aab`, `.env`, `.env.*`, `local.properties` e `/private-data/`.
