# Documentação do projeto

Use este índice para ligar guias de uso, decisões e casos de borda do projeto. Em cada guia, indique como começar e como conferir o resultado.

- [Configurar o ambiente Android](android-setup.md): Java, Android SDK, Gradle e validações locais.
- [Persistência local](persistence.md): schema Room v1, normalização, desfazer, migrações e DataStore.
- [Gerador local de contagens por versículo](corpus-generator.md): contrato, manifesto de limites, uso offline e fixture exclusivamente sintética.
- [Configuração do plano e escala 12×36](plan-schedule.md): recorrência semanal e cíclica 12×36, integração com `AdaptivePlanner`, persistência Room/DataStore e navegação da aba Plano.
- [Progresso por livro, histórico e estimativa](progress.md): ponderação por palavras, estados parciais, verificação fail-closed até `#3` e rota integrada em `MainActivity`.
- [Tela Hoje (recomendação e registro)](today.md): múltiplos trechos por data, início futuro, fuso local do dispositivo, registro manual/retroativo, desfazer e integração fail-closed em `MainActivity`.
- [Backup local (exportação e importação JSON v1)](backup.md): schema estrito, fingerprint SHA-256 sem texto/contagens, ordem de inserção para `undoLastEvent`, SAF com teto de `2 MiB` e integração na aba Plano.
- [Testes da jornada MVP e limites do runner](testing.md): matriz executados vs preparados, jornada offline com backup/rollback, limites de Robolectric vs `adb` e uso exclusivo de fixtures sintéticas.
