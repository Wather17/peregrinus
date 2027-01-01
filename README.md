# Peregrinus

Planejador adaptativo de leitura bíblica para Android, offline-first e sem texto bíblico embutido. A leitura acontece fora do app (por exemplo, em um Kindle); o aplicativo organiza o plano, recalcula a carga conforme o progresso real e evita tarefas atrasadas acumuladas ou penalidades.

Especificação completa: [docs/PRODUCT_SPEC.md](docs/PRODUCT_SPEC.md). Índice da documentação: [docs/README.md](docs/README.md).

## Funcionalidades integradas

- **Hoje** ([docs/today.md](docs/today.md)): recomendação diária com múltiplas faixas não contíguas, início futuro, fuso horário local do dispositivo, registro manual/retroativo sem dupla contagem e desfazer (`eventId`).
- **Progresso** ([docs/progress.md](docs/progress.md)): percentual ponderado por palavras, visão por livro/capítulo (com estado parcial), histórico por data real e estimativa no ritmo observado.
- **Plano** ([docs/plan-schedule.md](docs/plan-schedule.md)): datas inicial/final, recorrência semanal e cíclica **12×36**, velocidade/limite diário/margem de reserva, preferências locais (`DataStore`) e **backup local JSON v1 via SAF** ([docs/backup.md](docs/backup.md)) com teto de `2 MiB`, confirmação explícita antes de sobrescrever e zero permissões amplas de armazenamento.

## Política de dados e estado atual

- **Sem texto bíblico no app ou no repositório.** O app utiliza apenas metadados canônicos e contagens de palavras.
- **Dataset BLIVRE N4 (`#3`):** `app/src/main/assets/corpus.json` contém 66 livros, 1.189 capítulos, 31.102 versículos e 697.247 palavras derivadas da **Bíblia Livre (BLIVRE) 2018.2.0, variante N4**, licenciada sob **CC BY 3.0 Brasil** (ver [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)). A atribuição aparece na aba **Plano**. O app verifica o fingerprint SHA-256 do corpus na inicialização e permanece **fail-closed** se o asset estiver ausente, malformado ou divergente.
- **ARA não utilizada:** por ser obra protegida da SBB sem licença de mineração/publicação de contagens, a ARA não é baixada nem processada pelo repositório. Quem lê na ARA usa as contagens da BLIVRE como aproximação.
- **Licenças:** o código do app é MIT (`LICENSE`); o corpus derivado da BLIVRE continua sob CC BY 3.0 BR com atribuição. O corpus não é relicenciado como MIT.
- **Distribuição assinada manual e opcional.** O build `debug` local e o de PR geram APK **sem assinatura** (`app-debug-unsigned.apk`). Release oficial (tags `vX.Y.Z*`) e Debug de distribuição (`workflow_dispatch`) são workflows separados que exigem 8 secrets cadastrados manualmente pelo mantenedor; o repositório e os agentes nunca geram keystores, secrets nem releases automaticamente ([docs/RELEASE.md](docs/RELEASE.md)).

## Início rápido

```sh
python3 -m unittest discover -s tools/tests
./gradlew --no-daemon --max-workers=1 :app:testDebugUnitTest
./gradlew --no-daemon --max-workers=1 :app:lintDebug
./gradlew --no-daemon --max-workers=1 :app:assembleDebug
```

Guias detalhados:

- Ambiente Android (JDK 21, SDK 36, Gradle 8.13): [docs/android-setup.md](docs/android-setup.md)
- Build unsigned, Kover e R8: [docs/build.md](docs/build.md)
- Release oficial, Debug de distribuição, keystores e secrets: [docs/RELEASE.md](docs/RELEASE.md)
- Origem, licença e geração offline do dataset BLIVRE (`#3`): [docs/dataset.md](docs/dataset.md) e [docs/corpus-generator.md](docs/corpus-generator.md)
- Avisos de licença e atribuição: [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)
- Gates verificados (CI paralela com Kover/R8 e empacotamento), testes e roteiro de teste manual: [docs/testing.md](docs/testing.md)
