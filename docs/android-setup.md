# Ambiente Android

## Requisitos

- **JDK 21** (bytecode Java e Kotlin alinhado em target JVM 17).
- **Android SDK** `platforms;android-36` e `build-tools;35.0.0`.
- Defina `ANDROID_HOME` apontando para o SDK local ou crie `local.properties` com `sdk.dir=<caminho>` (arquivo não versionado).

Versões fixadas no repositório (`gradle/wrapper/gradle-wrapper.properties`, `gradle/libs.versions.toml` e `app/build.gradle.kts`):

- Gradle `8.13` (via `./gradlew`).
- Android Gradle Plugin `8.11.1`, Kotlin `2.2.21`, KSP `2.2.21-2.0.4`.
- Compose BOM `2025.12.01`, Material 3, `activity-compose` `1.12.1`, `core-ktx` `1.17.0`.
- Room `2.8.5` (schema exportado em `app/schemas/`), DataStore Preferences `1.2.1`.
- Robolectric `4.16.1`, JUnit `4.13.2`.
- `minSdk = 23`, `targetSdk = 36`, `compileSdk = 36`, `coreLibraryDesugaring` (`com.android.tools:desugar_jdk_libs:2.1.5`) habilitado para `java.time`.

## Validar localmente

Na raiz do repositório, execute:

```sh
python3 -m unittest discover -s tools/tests
./gradlew --no-daemon --max-workers=1 :app:testDebugUnitTest
./gradlew --no-daemon --max-workers=1 :app:lintDebug
./gradlew --no-daemon --max-workers=1 :app:assembleDebug
```

O app atual já inclui persistência local Room v1 + DataStore, as três abas (**Hoje**, **Progresso**, **Plano**), escala **12×36**, o corpus verificado da **Bíblia Livre (BLIVRE) N4** com verificação de fingerprint SHA-256 e exportação/importação JSON v1 via SAF. O manifesto desativa backup automático do Android (`android:allowBackup="false"`), não declara permissão de rede nem permissões amplas de armazenamento.

Como `debug` define `signingConfig = null`, o APK de desenvolvimento é gerado **sem assinatura** em `app/build/outputs/apk/debug/app-debug-unsigned.apk`. Detalhes de verificação e assinatura manual futura estão em [build.md](build.md).
