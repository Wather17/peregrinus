# Motor de plano adaptativo

Esta primeira implementação define um núcleo Kotlin puro e determinístico. Ela consome linhas do corpus com `bookId` estável, `bookOrder`, capítulo, versículo, contagem positiva de palavras e ordinal canônico contíguo. O adaptador para o schema do dataset deverá ser feito quando a dependência #2 estiver integrada.

## Contrato

- `CorpusVerse.ordinal` começa em zero e segue a ordem de livro, capítulo e versículo sem lacunas.
- `VerseRange` usa ordinais inclusivos. Registros repetidos, sobrepostos ou adjacentes são unidos por `normalize`; isso faz retroatividade e desfazer representáveis por substituir o conjunto de intervalos persistidos, sem alterar o corpus.
- O algoritmo nunca divide um versículo. Agrupa versículos contíguos até a meta diária, fechando o trecho na fronteira do versículo. Assim um capítulo pode ocupar vários dias; intervalos de progresso deixam lacunas sem serem atravessados por uma leitura recomendada.
- A data corrente é argumento explícito. O dia corrente conta se estiver selecionado. A data final também é inclusiva.
- Se a data final já passou, o motor recalcula a partir de hoje e retorna `DEADLINE_PASSED` junto com tarefas de hoje e uma nova data sugerida baseada no limite e margem. Se não houver dia selecionado, retorna `NO_READING_DAYS` sem sugestão.
- `margin` é a fração de sessões de leitura selecionadas mantida como reserva. Para 4 sessões e margem de 0,25, planeja-se 3 sessões; no cálculo da nova data, a capacidade necessária é dividida por `1 - margin` e arredondada para cima. Faixa válida: 0 a 0,9.
- Se um versículo sozinho exceder o limite diário, o plano retorna `OVER_LIMIT` e sugere uma data, preservando o versículo inteiro como unidade.

## Resultados

`ACTIVE` contém os intervalos recomendados em ordem canônica, no máximo uma tarefa por sessão disponível e a soma de palavras restantes. `DEADLINE_PASSED` também contém a nova recomendação recalculada a partir de hoje e a data sugerida. `COMPLETE` não contém tarefas nem sugestão; um corpus vazio é rejeitado para não confundir dataset ausente com progresso concluído. `NO_READING_DAYS` mantém a contagem restante e não cria prazo sugerido. `OVER_LIMIT` não emite tarefas parciais; indica o primeiro dia de sessão que acomoda a carga com a reserva configurada.

Tarefas atrasadas não viram itens vencidos separados: ao recalcular, todo conteúdo ainda não lido é distribuído a partir de hoje. Leituras adiantadas e registros retroativos reduzem a carga porque são subtraídos antes da distribuição. Alterar a data final só recalcula a recomendação; não muda os intervalos concluídos.

## Teste manual da regra

Os testes usam apenas corpus sintético rotulado: por exemplo, três versículos de 30 palavras têm 90 palavras restantes. Com limite diário 40 e margem 25%, são necessárias três sessões efetivas, elevadas para quatro sessões com reserva. Datas e resultado são calculados com `java.time`, inclusive a passagem por 29 de fevereiro de 2024.

Validação JVM independente do Gradle (quando os jars já estiverem em cache): compilar `AdaptivePlanner.kt` e `AdaptivePlannerTest.kt` com Kotlin 2.1.10 e executar a classe com JUnitCore. **Estado nesta preparação: NOT RUN.** A tentativa de iniciar `K2JVMCompiler` usando os jars existentes parou antes da compilação por falta de `org.jetbrains.kotlin.gradle.internal.analyzer.CompilationErrorException`; nenhum download, instalação ou tarefa Gradle foi executado. Isso não substitui a validação do projeto com Kotlin 2.2.21 e CI.
