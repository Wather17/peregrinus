# Motor de plano adaptativo

Esta implementação define um núcleo Kotlin puro e determinístico. Ela consome linhas do corpus com `bookId` estável, `bookOrder`, capítulo, versículo, contagem positiva de palavras e ordinal canônico contíguo. O adaptador para o schema do dataset deverá ser feito quando a dependência #2 estiver integrada.

## Contrato

- `CorpusVerse.ordinal` começa em zero e segue a ordem de livro, capítulo e versículo sem lacunas.
- `VerseRange` usa ordinais inclusivos. Registros repetidos, sobrepostos ou adjacentes são unidos por `normalize`; isso faz retroatividade e desfazer representáveis por substituir o conjunto de intervalos persistidos, sem alterar o corpus.
- O algoritmo nunca divide um versículo e nunca atravessa um ordinal já concluído dentro de um mesmo `VerseRange`.
- **Múltiplas faixas na mesma sessão:** quando leituras fora de ordem criam lacunas, duas ou mais faixas não contíguas podem compartilhar a mesma data (`PlannedReading.date`) em ordem canônica, desde que a soma de palavras do dia respeite `dailyWordLimit`.
- A data corrente é argumento explícito. O dia corrente conta se estiver selecionado. A data final também é inclusiva.
- **Prazo vencido (`DEADLINE_PASSED`):** quando `endDate < today` e há dias selecionados (`readingDays` não vazio), o motor não reporta `NO_READING_DAYS` mesmo que `today` não seja dia de leitura. Ele inicia no próximo dia selecionado (`>= today`), respeita o limite diário e calcula `suggestedEndDate` considerando a indivisibilidade dos versículos, múltiplas faixas por sessão e `margin`.
- `NO_READING_DAYS` ocorre apenas quando `readingDays` está vazio ou quando o intervalo ativo `[today, endDate]` não contém nenhum dia selecionado.
- `margin` é a fração de sessões de leitura selecionadas mantida como reserva. Para 4 sessões e margem de 0,25, planeja-se 3 sessões; no cálculo da nova data, escolhe-se o menor total de slots `S` tal que `maxOf(1, floor(S * (1 - margin))) >= requiredSessions`. Faixa válida: 0 a 0,9.
- **Versículo maior que o limite (`OVER_LIMIT` sem prazo enganoso):** se algum versículo ainda não lido tiver `wordCount > dailyWordLimit`, aumentar o prazo não torna o plano viável. O motor retorna `OVER_LIMIT`, `readings = emptyList()`, `suggestedEndDate = null` e `minimumDailyWordLimit = maxRemainingVerseWords`.
- Quando todo versículo restante cabe individualmente no limite, a viabilidade e a sugestão de `suggestedEndDate` usam empacotamento guloso canônico por limite (`packGreedilyByLimit`), garantindo que replanejar até `suggestedEndDate` seja sempre `ACTIVE`.

## Resultados

`ACTIVE` contém os intervalos recomendados em ordem canônica (podendo repetir a mesma data para faixas separadas por lacunas concluídas), no máximo `plannedSlots` datas distintas e soma de palavras restantes. `DEADLINE_PASSED` mantém `availableReadingDays = 0` (janela original encerrada), inclui as tarefas redistribuídas a partir do próximo dia selecionado e informa `suggestedEndDate` viável. `COMPLETE` não contém tarefas, prazo sugerido nem `minimumDailyWordLimit`; um corpus vazio é rejeitado para não confundir dataset ausente com progresso concluído.

Tarefas atrasadas não viram itens vencidos separados: ao recalcular, todo conteúdo ainda não lido é distribuído a partir do próximo dia selecionado. Leituras adiantadas e registros retroativos reduzem a carga porque são subtraídos antes da distribuição. Alterar a data final só recalcula a recomendação; não muda os intervalos concluídos.

## Compatibilidade com `minSdk = 23` (`java.time`)

O domínio usa `java.time.LocalDate` e `java.time.DayOfWeek` conforme o contrato da issue #4. Para manter `minSdk = 23` sem elevar a versão mínima silenciosamente, o projeto habilita `isCoreLibraryDesugaringEnabled = true` em `app/build.gradle.kts` com `com.android.tools:desugar_jdk_libs:2.1.5` (publicado no Google Maven).

## Teste e estado da validação

Os testes em `app/src/test/java/org/peregrinus/app/domain/AdaptivePlannerTest.kt` usam apenas corpus sintético rotulado (nunca texto bíblico ou contagens ARA), cobrindo:

- múltiplos intervalos não contíguos no mesmo dia sem atravessar lacunas concluídas;
- versículo maior que `dailyWordLimit` retornando `minimumDailyWordLimit` sem `suggestedEndDate` enganoso (e liberando quando já lido);
- sugestão de prazo considerando indivisibilidade e replanejamento `ACTIVE`;
- prazo vencido em dia não selecionado agendando no próximo dia válido com e sem margem;
- ano bissexto (`2024-02-29`), reserva por margem, normalização e rejeição de corpus vazio/não canônico.

No AGY Remote (`devbox`), a execução Gradle continua bloqueada por `HTTP/2 429` no Maven Central (`repo.maven.apache.org`) ao resolver `com.google.devtools.ksp:2.2.21-2.0.4`. A validação real de testes unitários, `lintDebug` e `assembleDebug` deve ocorrer em ambiente com acesso completo às dependências (Codex Cloud / CI).
