# Ambiente Android

## Requisitos

- JDK 21 (bytecode Java e Kotlin alinhado em target JVM 17).
- Android SDK Platform 36 e Build Tools 35.0.0.
- Android Studio pode fornecer o SDK; defina `ANDROID_HOME` ou crie `local.properties` com `sdk.dir` para apontar ao SDK local. `local.properties` não deve ser versionado.

O projeto fixa Gradle 8.13, Android Gradle Plugin 8.11.1, Kotlin 2.2.21 e KSP 2.2.21-2.0.4. Core library desugaring (`com.android.tools:desugar_jdk_libs:2.1.5`) está habilitado para suportar `java.time` com `minSdk = 23`. Compose Material 3, Room e DataStore são dependências locais da aplicação; o bootstrap ainda não define tabelas nem políticas de produto.

## Validar

Na raiz do repositório, execute:

```sh
./gradlew --no-daemon --max-workers=1 :app:testDebugUnitTest
./gradlew --no-daemon --max-workers=1 :app:lintDebug
./gradlew --no-daemon --max-workers=1 :app:assembleDebug
```

O teste Compose roda em JVM com Robolectric e verifica a tela inicial e a seleção de destinos, sem emulador. Como o build type `debug` usa `signingConfig = null`, o APK de desenvolvimento é criado em `app/build/outputs/apk/debug/app-debug-unsigned.apk` sem assinatura. A GitHub Actions executa as três tarefas em um único job e publica esse APK por sete dias. Não configure keystore ou credenciais para este fluxo.

O manifesto desativa o backup automático do Android; o bootstrap ainda não define exportação de dados. A aplicação não declara permissão de rede e não configura serviços remotos.

As compilações precisam baixar dependências Gradle e Maven na primeira execução; depois que estiverem no cache, as tarefas de build rodam localmente.
