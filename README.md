# Peregrinus

Planejador adaptativo de leitura bíblica para Android, offline-first e sem texto bíblico embutido. A leitura acontece fora do app (por exemplo, em um Kindle); o aplicativo organiza o plano, recalcula a carga conforme o progresso real e evita tarefas atrasadas acumuladas ou penalidades.

Especificação completa: [docs/PRODUCT_SPEC.md](docs/PRODUCT_SPEC.md). Índice da documentação: [docs/README.md](docs/README.md).

## Funcionalidades integradas em `main` (`47a893b`)

- **Hoje** ([docs/today.md](docs/today.md)): recomendação diária com múltiplas faixas não contíguas, início futuro, fuso horário local do dispositivo, registro manual/retroativo sem dupla contagem e desfazer (`eventId`).
- **Progresso** ([docs/progress.md](docs/progress.md)): percentual ponderado por palavras, visão por livro/capítulo (com estado parcial), histórico por data real e estimativa no ritmo observado.
- **Plano** ([docs/plan-schedule.md](docs/plan-schedule.md)): datas inicial/final, recorrência semanal e cíclica **12×36**, velocidade/limite diário/margem de reserva, preferências locais (`DataStore`) e **backup local JSON v1 via SAF** ([docs/backup.md](docs/backup.md)) com teto de `2 MiB`, confirmação explícita antes de sobrescrever e zero permissões amplas de armazenamento.

## Política de dados e estado atual

- **Sem texto bíblico no app ou no repositório.** O app utiliza apenas metadados canônicos e contagens de palavras.
- **Dataset ARA bloqueado (`#3`):** nenhuma fonte oficial ARA foi autorizada, copiada ou processada. Em produção, `UnverifiedCorpusCompletenessVerifier` mantém o app **fail-closed** (sem porcentagens, recomendações ou registros fictícios; apenas plano e backup de plano funcionam sem corpus).
- **Sem chaves privadas nem releases publicadas.** O build `debug` gera APK **sem assinatura** (`app-debug-unsigned.apk`).

## Início rápido

```sh
python3 -m unittest discover -s tools/tests
./gradlew --no-daemon --max-workers=1 :app:testDebugUnitTest
./gradlew --no-daemon --max-workers=1 :app:lintDebug
./gradlew --no-daemon --max-workers=1 :app:assembleDebug
```

Guias detalhados:

- Ambiente Android (JDK 21, SDK 36, Gradle 8.13): [docs/android-setup.md](docs/android-setup.md)
- Build unsigned e preparação para assinatura manual: [docs/build.md](docs/build.md)
- Origem legal, limites e gerador offline do dataset (`#3`): [docs/dataset.md](docs/dataset.md) e [docs/corpus-generator.md](docs/corpus-generator.md)
- Gates verificados, testes pendentes e roteiro de teste manual: [docs/testing.md](docs/testing.md)
