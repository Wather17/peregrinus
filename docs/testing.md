# Estratégia de validação e estado dos testes

## Gates da CI (`Android CI`)

Workflow definido em `.github/workflows/android-ci.yml`:

1. (PR #13 / #2) `python3 -m unittest discover -s tools/tests`
2. Confirma ausência de `$HOME/.android/debug.keystore`
3. `./gradlew --no-daemon --max-workers=1 :app:testDebugUnitTest :app:lintDebug :app:assembleDebug`
4. Verifica integridade (`unzip -t`), ausência de assinatura (`apksigner verify` deve falhar) e ausência de `META-INF/*.RSA|DSA|EC|SF|MF` no APK gerado (`app-debug-unsigned.apk` após PR #15 / #14).
5. Publica o APK unsigned como artifact por 7 dias.

## Limites e lacunas atuais

- **Workflow `Android CI` (id `474747621`):** temporariamente `disabled_manually` pelo controlador até 18h horário do Acre (UTC-5).
- **AGY Remote (`devbox`):** `repo.maven.apache.org` retorna `HTTP/2 429` (rate limit no egress compartilhado) para `com.google.devtools.ksp:2.2.21-2.0.4`, impedindo execução completa das tasks Gradle neste sandbox.
- **Testes Python (PR #13 / #2):** verificados em `devbox` (`9/9 OK` em `0.019s`, sem depender de Maven).
- **Testes de domínio/persistência (PR #16 / #4 e PR #17 / #5):** código e testes unitários sintéticos preparados em draft; execução Gradle pendente de acesso ao Maven Central / reativação da CI.
- **Testes instrumentados em dispositivo/emulador:** não executados neste ciclo; cobertura atual planejada via Robolectric/JVM e validação manual futura.
- **Dataset ARA real:** bloqueado pela issue #3; nenhum teste atual valida contagens ARA reais.
