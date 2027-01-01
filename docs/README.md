# Documentação do projeto

Use este índice para ligar guias de uso, decisões e casos de borda do projeto. Em cada guia, indique como começar e como conferir o resultado.

- [Especificação do MVP](PRODUCT_SPEC.md): escopo, direção visual e restrições do produto.
- [Configurar o ambiente Android](android-setup.md): JDK 21, Android SDK 36, Gradle 8.13 e validações locais.
- [Build unsigned, toolchain e gates da CI](build.md): toolchain fixada, APK debug sem assinatura, Kover/R8, `android-ci.yml` paralelo e uso exclusivo de retry na CI.
- [Release, debug de distribuição e assinatura](RELEASE.md): as 3 trilhas de APK, geração manual de keystores, 8 secrets isolados, tags SemVer, fórmulas de `versionCode`, download/instalação e validação local (sem chaves no repo).
- [Origem e limites do dataset](dataset.md): BLIVRE N4 (CC BY 3.0 BR), procedência, checksums, geração offline e política sem texto bíblico.
- [Gerador local de contagens por versículo](corpus-generator.md): contrato JSON v1, preparação VPL da BLIVRE, manifesto de limites, uso offline e fixture sintética.
- [Algoritmo adaptativo](algorithm.md): distribuição por palavras, indivisibilidade de versículos e casos de borda.
- [Persistência local](persistence.md): schema Room v1, normalização, desfazer, migrações e DataStore.
- [Configuração do plano e escala 12×36](plan-schedule.md): recorrência semanal e cíclica 12×36, integração com `AdaptivePlanner`, persistência Room/DataStore e navegação da aba Plano.
- [Progresso por livro, histórico e estimativa](progress.md): ponderação por palavras, estados parciais, verificação fail-closed até `#3` e rota integrada em `MainActivity`.
- [Tela Hoje (recomendação e registro)](today.md): múltiplos trechos por data, início futuro, fuso local do dispositivo, registro manual/retroativo, desfazer e integração fail-closed em `MainActivity`.
- [Backup local (exportação e importação JSON v1)](backup.md): schema estrito, fingerprint SHA-256 sem texto/contagens, ordem de inserção para `undoLastEvent`, SAF com teto de `2 MiB` e integração na aba Plano.
- [Validação, estado dos testes e roteiro manual](testing.md): gates de CI (Kover, R8, empacotamento), matriz executados vs preparados, jornada offline com backup/rollback, limites de Robolectric vs `adb` e instruções de teste manual.
