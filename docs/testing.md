# Estratégia de validação, estado dos testes e roteiro manual

> Nota de branch: o PR `#23` (`issue/10-mvp-journey`) mantém seu próprio `docs/testing.md` com detalhes de `MvpJourneyTest`. Este arquivo será consolidado com os números finais e links do PR `#23` somente após o merge de `#23`.

## Gates da CI (`Android CI`)

Workflow definido em `.github/workflows/android-ci.yml`:

1. `python3 -m unittest discover -s tools/tests`
2. Confirma ausência de `$HOME/.android/debug.keystore`
3. `./gradlew --no-daemon --max-workers=1 :app:testDebugUnitTest :app:lintDebug :app:assembleDebug`
4. Verifica integridade (`unzip -t`), ausência de assinatura (`apksigner verify` deve falhar) e ausência de `META-INF/*.RSA|DSA|EC|SF|MF` em `app/build/outputs/apk/debug/app-debug-unsigned.apk`
5. Publica `peregrinus-debug-apk` por 7 dias

## Estado verificado dos gates

| Referência | Escopo | Resultado verificado |
| :--- | :--- | :--- |
| **`main` (`47a893b`, após PR `#22` / `#9`)** | Último gate completo verificado no Codex Cloud | **124/124** testes Android + **10/10** Python + `lintDebug` + `assembleDebug` unsigned |
| **PR `#23` (`issue/10-mvp-journey`, `#10`)** | Checkpoint de jornada MVP offline (`MvpJourneyTest`) | **Em validação no Codex Cloud** — não reportar como verde nem estimar contagens antes do resultado |
| **Workflow `Android CI` (GitHub Actions)** | CI remota | Temporariamente desativado manualmente pelo controlador até 18h horário do Acre (UTC-5) |
| **AGY Remote (`devbox`)** | Validação local de build Android | `repo.maven.apache.org` retorna `HTTP/2 429` para `com.google.devtools.ksp:2.2.21-2.0.4` (sem retry Gradle em loop); apenas testes Python/JVM puros e revisão documental |
| **Instrumentação (`connectedDebugAndroidTest` / `adb`)** | Emulador / dispositivo físico | **Não executado** (sem `adb`/dispositivo no remoto nem no Cloud) |

## Limitações conhecidas

- **Dataset ARA (`#3`):** bloqueado por autorização/licença. Nenhum teste atual valida contagens ARA reais; o app permanece fail-closed em produção.
- **Dispositivo físico:** testes Robolectric/Compose não substituem validação em aparelho real para:
  - seletor nativo **SAF** (`CreateDocument`/`OpenDocument`) e provedores de armazenamento OEM/nuvem;
  - **TalkBack** real (ordem auditiva de foco e anúncios `liveRegion`);
  - renderização real (fontes OEM, cortes/notch, barras do sistema, teclado IME e `fontScale`);
  - ciclo de vida Android/ART em `minSdk 23` com `coreLibraryDesugaring`, morte de processo e Doze.

## Roteiro para teste manual (amanhã)

> Não instale nem distribua APK sem assinatura em contexto de produção; para instalar manualmente no seu aparelho, assine externamente com sua própria keystore fora do repositório (ver [build.md](build.md)). **Não** use nem busque texto ARA sem permissão/licença verificada.

1. **Estado inicial sem corpus (fail-closed):**
   - Abra **Hoje** → confirme estado *"Dataset indisponível"* (sem `%`, sem recomendações, sem botão de registro).
   - Abra **Progresso** → confirme *"Progresso indisponível"* (sem `%`).
   - Abra **Plano** → confirme aviso *"Nenhum dataset de leitura carregado"*.
2. **Plano e preferências offline:**
   - Em **Plano**, informe data inicial/final válidas, teste recorrência semanal e o preset **12×36**, ajuste limite diário/margem e salve.
   - Alterne tema (**Sistema** / **Claro** / **Escuro**) e *"Mostrar tempo estimado"*.
   - Feche completamente o app e reabra em modo avião → confirme que plano e preferências persistiram.
3. **Backup local JSON via SAF (somente plano sem corpus):**
   - Em **Plano → Backup local (JSON)**, toque em **Exportar backup**, escolha um local no seletor nativo SAF e confirme feedback de sucesso.
   - Inspecione o `.json` salvo e confirme que **não** contém texto bíblico nem `word_count`.
   - Altere uma data no plano, salve, e toque em **Importar backup** selecionando o arquivo salvo:
     - confirme que o diálogo **Confirmar importação** aparece;
     - toque em **Cancelar** e confirme que o plano atual **não** mudou;
     - repita, toque em **Confirmar importação** e confirme que os campos do plano voltaram ao valor do backup.
   - Teste cancelar o seletor SAF e confirme feedback neutro sem crash.
4. **Acessibilidade e legibilidade:**
   - Aumente o tamanho da fonte do sistema e alterne entre tema claro e escuro; confira rolagem e ausência de sobreposição nas três abas.
   - Se possível, teste navegação básica com **TalkBack** nos botões **Salvar plano**, **Exportar backup** e **Importar backup**.
5. **Preparação legal legítima para `#3`:**
   - Antes de qualquer geração de dataset real, confirme formalmente a licença/autorização da fonte ARA e dos limites de capítulos/versículos. Mantenha os arquivos fora do Git e use `tools/generate_dataset.py` conforme [dataset.md](dataset.md).
