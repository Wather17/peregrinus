# Peregrinus — especificação do MVP

## Objetivo

Desenvolver um aplicativo Android nativo que organize a leitura integral da Bíblia dentro de um período determinado, recalculando automaticamente a quantidade de leitura necessária conforme o progresso real do usuário.

O aplicativo não será um leitor bíblico. A leitura ocorre em outro meio, como um Kindle; o aplicativo é exclusivamente para planejamento e registro do progresso.

## Stack tecnológica

- Kotlin.
- Jetpack Compose.
- Material Design 3.
- Room para persistência local.
- DataStore para preferências.
- Gradle com Kotlin DSL.
- Arquitetura simples, testável e offline-first.
- Sem backend, autenticação ou dependências de serviços externos.

## Base bíblica

Utilizar a **Bíblia Livre (BLIVRE) 2018.2.0, variante N4** (Novo Testamento baseado em Nestle 1904, texto crítico), em português do Brasil, como referência para as contagens de palavras.

A ARA (Almeida Revista e Atualizada, © SBB) foi descartada como fonte do dataset por ser obra protegida sem autorização para mineração/publicação de contagens derivadas. O usuário continua livre para ler a ARA ou outra tradução fora do app; as contagens da BLIVRE são uma aproximação do esforço de leitura.

A tradução deverá servir exclusivamente como fonte para gerar um dataset estático contendo:

- Identificador do livro.
- Ordem canônica.
- Capítulo.
- Versículo.
- Quantidade de palavras.

Considerar o cânon protestante de 66 livros.

Não é necessário incorporar ou distribuir o texto bíblico no aplicativo. O dataset derivado da BLIVRE é licenciado sob **CC BY 3.0 Brasil** e exige atribuição aos autores (ver `THIRD_PARTY_NOTICES.md`); o código do projeto permanece sob MIT. Não substituir silenciosamente a BLIVRE por outra tradução nem inventar contagens.

Criar um script reproduzível para preparação da fonte, geração e validação do dataset.

## Algoritmo adaptativo

O principal diferencial do aplicativo será seu algoritmo de planejamento.

A carga diária deverá ser calculada considerando:

- Quantidade de palavras ainda não lidas.
- Dias disponíveis até a data final.
- Dias da semana selecionados para leitura.
- Progresso efetivamente registrado.

A quantidade de palavras deverá representar o esforço de leitura, enquanto os capítulos serão preferencialmente utilizados como unidades de divisão.

Requisitos:

- Redistribuir automaticamente leituras não realizadas pelos dias restantes.
- Não acumular tarefas atrasadas.
- Reduzir a carga futura quando o usuário adiantar leituras.
- Permitir marcar capítulos e intervalos de versículos fora da programação.
- Permitir registrar leituras retroativamente.
- Não contabilizar duas vezes conteúdos já lidos.
- Permitir desfazer registros incorretos.
- Permitir alterar a data final sem perder o progresso.
- Preservar a ordem canônica para os conteúdos ainda não lidos.
- Identificar quando a carga necessária ultrapassar um limite diário configurável e sugerir uma nova data final.
- Tratar corretamente anos bissextos, datas vencidas e planos concluídos.

O algoritmo deverá ser determinístico, independente da interface e amplamente coberto por testes unitários.

## Interface

Manter apenas três telas principais.

### Hoje

- Leitura recomendada para o dia.
- Checklist de capítulos.
- Possibilidade de registrar leitura adicional.
- Tempo estimado de leitura.
- Progresso geral.
- Indicação discreta quando o plano for recalculado.

### Progresso

- Percentual total da Bíblia concluído, ponderado pela quantidade de palavras.
- Progresso individual de cada livro.
- Visualização dos capítulos lidos e não lidos.
- Histórico de leitura.
- Estimativa de conclusão baseada no ritmo real.

### Plano

- Data inicial e final.
- Configuração dos dias disponíveis.
- Suporte a recorrências alternadas, incluindo escala 12×36.
- Velocidade estimada de leitura.
- Limite diário de leitura.
- Configuração opcional de margem para imprevistos.
- Exportação e importação local do progresso.

## Direção visual

Desenvolver uma interface minimalista, contemplativa e agradável, com excelente legibilidade.

- Tema claro e escuro.
- Tipografia elegante.
- Poucos elementos decorativos.
- Navegação simples.
- Acessibilidade.
- Identidade visual sóbria.

Evitar qualquer aparência de aplicativo corporativo de produtividade.

## Restrições de escopo

Não implementar:

- Leitor bíblico.
- Inteligência artificial.
- Gamificação.
- XP, níveis, conquistas ou streaks.
- Ranking.
- Penalidades por dias perdidos.
- Recursos sociais.
- Sincronização com o Kindle.
- Serviços em nuvem.
- Analytics.
- Complexidade arquitetural desnecessária.

A filosofia do projeto é adaptar o plano à vida do usuário, e não obrigar o usuário a adaptar sua vida ao plano.

## Processo de desenvolvimento

1. Definir um nome adequado para o projeto e criar o repositório.
2. Inicializar o projeto utilizando o Agents e o agent-init.
3. Consultar as skills disponíveis e utilizar refine-issues para estruturar as issues.
4. Organizar as dependências entre as issues para permitir execução autônoma e paralela quando seguro.
5. Utilizar a skill swarm-autonomus-batch para coordenar a implementação.
6. Configurar CI proporcional à complexidade do projeto.
7. Implementar testes unitários, testes de persistência e testes essenciais de interface.
8. Documentar a arquitetura, o algoritmo, a origem do dataset e os procedimentos de build.
9. Executar as validações técnicas necessárias durante o desenvolvimento.
10. Preparar o projeto para assinatura e distribuição posterior.

Não bloquear todo o desenvolvimento por questões que possam ser resolvidas posteriormente. Quando uma issue depender necessariamente de intervenção humana, documentar o bloqueio e continuar com as demais.

Não criar chaves privadas de assinatura nem publicar releases. Essas etapas serão realizadas manualmente pelo mantenedor.

O objetivo é entregar um MVP funcional, validado, documentado e pronto para que a intervenção final do mantenedor seja essencialmente configurar as chaves de assinatura e gerar os builds de distribuição.

Priorizar simplicidade, confiabilidade e conclusão. Não expandir o escopo sem necessidade.
