# Virada para o modelo de etapa/resultado — design

- **Issue:** #108 · **Base:** RFC `2026-11-30-application-status-model-rfc.md` e fase 1 (PR #117, não mergeado)
- **Data:** 2026-12-01
- **Repos:** backend (`SpringBoot-JobApplyTracker`) e frontend (`React-JobApplyTracker`)

## 1. Intenção

O mantenedor não quer fila nem tela de revisão. A migração converte o que der, em melhor esforço. O que não converter fica exatamente como está e só é cobrado quando alguém editar o registro. A partir da virada, **todo mundo grava e lê o modelo novo** (etapa + resultado + aguardando): formulário web, API REST, MCP (ChatGPT), assistente e n8n. Assim os números param de mentir: vaga cancelada deixa de contar como rejeição, e ghosting passa a significar "a empresa sumiu", não "faz 30 dias que ninguém editou".

### Objetivos
- Modelo novo vira a fonte da verdade de leitura e escrita em todos os consumidores.
- Conversão de melhor esforço com as regras da §3. Sem estado `NEEDS_REVIEW`.
- Registro não convertido aparece com o rótulo antigo. Ao salvar uma edição de conteúdo, exige etapa.
- Ghosting calculado, nunca gravado.

### Não-objetivos
- Tela ou fila de revisão.
- Tabela de atividades (contatos, entrevistas individuais), datas de entrada em etapa, follow-ups.
- Mudar o que a gamificação recompensa (só troca a fonte do sinal).
- Remover a coluna `status` do banco (fica para a fase de limpeza).

### Anti-objetivos (falha mesmo que "funcione")
- A conversão inventar um resultado que o dado não sustenta: `Approved` é exceção explícita do mantenedor.
- Uma automação (n8n/ChatGPT) gravar um registro sem etapa.
- Números do dashboard mudarem sem explicação: o PR precisa listar o que muda.
- Ghosting aparecer em candidatura encerrada, arquivada ou em rascunho.

## 2. Abordagens consideradas

| | Descrição | Troca | Decisão |
|---|---|---|---|
| A | Modelo novo + sincronizar status antigo de volta | Menor, mas a tradução reversa mente (cancelada→Rejected) | Descartada |
| **B** | **Virada completa: todos os consumidores leem e gravam os campos novos; `status` vira só leitura** | Maior entrega, números corretos de uma vez | **Escolhida pelo mantenedor** |
| C | Híbrido: migra o visível, sincroniza o resto | Dois mundos por mais tempo | Descartada |

Entrega em dois PRs: backend primeiro (aceita status antigo exato durante a transição, então o frontend atual não quebra) e depois o frontend.

## 3. Regras de conversão (decididas com o mantenedor)

Chave = valor trimado, sem diferenciar maiúsculas; aliases = rótulo V29, `displayName` do enum, nome da constante.

| Legado | Etapa | Resultado | Aguardando |
|---|---|---|---|
| `NULL` + `to_send_later` + sem data | DRAFT | — | — |
| `RH` com data | APPLIED | — | — |
| `Pending HR Response` | RECRUITER_SCREEN | — | COMPANY |
| `Pending Hiring Manager Response`, `FIZ_A_HIRING_MANAGER_*` | HIRING_MANAGER | — | COMPANY |
| `FIZ_A_RH_*` | RECRUITER_SCREEN | — | COMPANY |
| `Technical Test`, `TESTE_TECNICO` | ASSESSMENT | — | — |
| `Pending Technical Test Response`, `FIZ_TESTE_TECNICO_*` | ASSESSMENT | — | COMPANY |
| `ENTREVISTA_MARCADA` | INTERVIEW | — | — |
| `Offer Negotiation`, `RH (Negociação)`, `RH_NEGOCIACAO` | OFFER | — | — |
| `Approved` | OFFER | HIRED | — |
| `Tarde demais`, `TARDE_DEMAIS` | APPLIED se tem data, senão DRAFT | WITHDREW | — |
| `Rejected`, `REJEITADO`, `Rejeitado` sem data e sem anterior | DRAFT (rascunho expirado pelo scheduler antigo) | — | — |
| Rejected-família, anterior com etapa aberta | etapa do anterior | REJECTED | — |
| Rejected-família, demais | APPLIED | REJECTED | — |
| `Ghosting`, anterior = encerramento (Rejected/Approved/Tarde demais) | aplica a regra do anterior | idem | — |
| `Ghosting`, anterior = etapa aberta | etapa do anterior | — | COMPANY |
| `Ghosting`, sem anterior ou anterior não mapeável, com data | APPLIED | — | COMPANY |
| Qualquer outro caso (desconhecido, `RH` sem data, rascunho inconsistente, Ghosting sem data) | **não convertido** | | |

Vaga cancelada (`ROLE_CANCELLED`) nunca vem da conversão: o legado `Rejected` misturava as duas coisas, e quem separa é a edição manual.

## 4. Modelo e persistência

- Colunas novas (já no V40 do PR #117, que ainda não foi para produção, então **o V40 é reescrito, não somado**): `stage`, `outcome`, `waiting_on`, `legacy_status`. **`status_migration` sai.**
- **Não convertido** ⇔ `stage IS NULL AND legacy_status IS NOT NULL`. **Nunca tentado** ⇔ `legacy_status IS NULL` (o backfill usa isso para ser idempotente).
- `status` (coluna antiga) fica congelado: não é mais escrito nem lido por regra de negócio. Serve só para exibir o rótulo de registro não convertido, via `legacy_status`.
- Registros criados depois da virada têm `status` e `legacy_status` nulos e `stage` preenchido. Nenhum código pode voltar a interpretar `status IS NULL` como rascunho. *(Decisão minha.)*
- `to_send_later` passa a ser derivado: `stage == DRAFT`. Continua gravado enquanto existir, para não quebrar índices e consultas nativas.
- `applicationDate`: obrigatória para qualquer etapa ≠ DRAFT (mesma regra de hoje, trocando "status" por "etapa"). Mudar para DRAFT limpa a data.
- Restrições de consistência (validadas no serviço, sem CHECK no banco):
  - `outcome` só existe com `stage` não nulo. DRAFT aceita `outcome` apenas `WITHDREW`.
  - `HIRED` exige `stage = OFFER`.
  - `waitingOn` é ignorado (gravado nulo) quando há `outcome` ou `stage = DRAFT`.

## 5. Ghosting calculado

`isGhosting = stage != null && stage != DRAFT && outcome == null && waitingOn != CANDIDATE && !archived && updatedAt < now - 30 dias`

- `waitingOn` nulo conta como aguardando a empresa. Só `CANDIDATE` tira a candidatura do ghosting.
- Exposto no `ApplicationResponse` como `ghosting: boolean`. Contado no dashboard e nas métricas com a mesma regra, numa query só (JPQL) para não divergir.
- **O scheduler noturno é removido.** Nada é gravado.
- Limite de 30 dias numa constante de configuração (`app.applications.ghosting-after-days`, default 30).

## 6. Contrato de escrita (API REST e MCP)

Campos novos nos requests `ApplicationRequest` (PUT/POST), `ApplicationPatchRequest` e no novo `UpdateStageRequest`: `stage`, `outcome`, `waitingOn`.

Resolução da etapa em cada escrita de conteúdo:
1. Veio `stage` (com ou sem `outcome`/`waitingOn`) → usa.
2. Senão, veio `status` legado → passa pelo conversor da §3. Se converter, usa. Se não converter, **400** com mensagem dizendo para enviar `stage`.
3. Senão (não mexeu em status/etapa) → mantém a etapa atual. **Se o registro está não convertido, 400** ("este registro usa um status antigo; informe a etapa"). Essa é a regra "editar e salvar obriga escolher".

Operações que **não** exigem etapa mesmo em registro não convertido, porque não são "editar e salvar": arquivar/restaurar, marcar DM enviada, ligar/desligar lembrete, excluir, gerar currículo/rascunho de e-mail. *(Decisão minha: bloquear essas ações prenderia o usuário sem motivo.)*

Endpoints:
- `PATCH /applications/{id}/status` continua existindo (aceita legado convertível) e ganha o irmão `PATCH /applications/{id}/stage` com `{stage, outcome?, waitingOn?}`.
- `GET /applications/statuses` continua (compat). Novo `GET /applications/stages` devolve o catálogo `{stages:[{key,label}], outcomes:[...], waitingOn:[...]}` com rótulos PT-BR, para o front e o MCP não hardcodarem.
- Filtros (`ApplicationFilter`, `ExportFilters`, busca do assistente): ganham `stage`, `outcome`, `ghosting`. O filtro `status` antigo continua aceito: converte para etapa/resultado pelo conversor e filtra nos campos novos. `TO_SEND_LATER` vira `stage=DRAFT`.

MCP:
- `Create-Application`, `Update-Application`, `Patch-Application`: novos parâmetros `stage`, `outcome`, `waitingOn`. Descrição deixa claro que `status` é legado.
- Novo `Update-Application-Stage` (substitui o uso de `Update-Application-Status`, que segue funcionando para legado convertível). Mesma regra de rejeição do atual: mudar resultado não arquiva.
- `List-Statuses` passa a devolver o catálogo novo com o significado de cada valor (texto da RFC §3.1). Os recursos `Application Statuses` e `Application Creation Rules` são reescritos para o modelo novo (APPLIED = enviado, sem contato implícito).
- `Get-Analytics`: rates por `outcome` (rejeição só `REJECTED`), ghosting pela regra da §5, breakdown por etapa e resultado.
- n8n `Candidaturas enviadas → Applywell`: trocar `status:"RH"` por `stage:"APPLIED"`. Pode ser feito depois do deploy do backend, porque `RH` continua aceito.

## 7. Consumidores de leitura no backend

| Consumidor | Hoje | Depois |
|---|---|---|
| `DashboardService` | listas de strings | `toSendLater` = DRAFT; `waitingResponses` = aberta e aguardando empresa; `rejectedCount` = REJECTED; `ghostingCount` = §5. Novo `cancelledCount`? **Não**, fora de escopo |
| `InterviewMetricsService` | grava `interview_events` ao entrar em 11 status | grava ao **entrar** numa etapa ∈ {RECRUITER_SCREEN, HIRING_MANAGER, ASSESSMENT, INTERVIEW, OFFER} vinda de etapa fora desse conjunto (mesma semântica de hoje). `old/new_status` recebem a chave da etapa |
| `GamificationService` | status strings | interview progress = entrar no mesmo conjunto acima; OFFER_WON = entrar em OFFER; GHOSTBUSTER = existe candidatura com `isGhosting` |
| `McpAnalyticsTools` | strings + `updatedAt` | ver §6 |
| `ApplicationSpecifications` / assistente | `status` | `stage`/`outcome`/ghosting; aliases do assistente traduzem nome antigo → etapa/resultado pelo conversor |
| `ExportColumn` | `status` | colunas `stage`, `outcome`, `waiting_on`, `ghosting`, e `legacy_status` só quando não convertido |
| `ApplicationRepository` | queries por `status` | equivalentes por `stage`/`outcome` |

## 8. Frontend

- **Formulário (`ApplicationForm`):**
  - O select de status sai. Entram **Etapa** (obrigatório; "Rascunho" equivale a "To Send Later"), **Resultado** (opcional: em andamento / Contratado / Rejeitada / Vaga cancelada / Desisti) e **Aguardando** (Empresa / Eu; só aparece com resultado "em andamento" e etapa ≠ Rascunho; padrão Empresa).
  - Registro não convertido abre com Etapa vazia, um aviso "Status antigo: *Approved* — escolha a etapa para salvar" e o botão salvar bloqueado até escolher.
  - A confirmação de entrevista passa a disparar ao entrar numa etapa do conjunto da §7.
- **Lista / tabela / cards:** a coluna e o badge de status mostram a etapa (ou o resultado, se encerrada) e um selo "ghosting" quando calculado. Não convertido mostra o rótulo antigo em itálico.
- **Board:** colunas por etapa (DRAFT…OFFER). Encerradas ficam numa coluna "Encerradas" com o resultado no card. Não convertidas, numa coluna "Status antigo".
- **Filtros:** status → etapa, resultado, "só ghosting".
- **Métricas:** funil por etapa alcançada (Applications → Applied → Recruiter/HM → Assessment → Interview → Offer → Hired). Breakdown por etapa e por resultado. Filtro de família vira filtro de etapa.
- **Dashboard:** mesmos cards, lendo os campos novos do backend (o contrato `DashboardSummaryResponse` não muda de forma).
- Rótulos PT-BR vêm de `GET /applications/stages`, com fallback estático em `src/lib/stages.ts` (substitui `statuses.ts`).

### Esboço do formulário

```
Etapa *        [ Candidatura enviada ▾ ]
Resultado      [ Em andamento ▾ ]      (Contratado | Rejeitada | Vaga cancelada | Desisti)
Aguardando     (•) Empresa  ( ) Eu
--------------------------------------------------
⚠ Status antigo: "Approved". Escolha a etapa para salvar.   (só em não convertido)
```

## 9. Migração e deploy

1. Reescrever V40 (sem `status_migration`); ajustar mapper/backfill às regras da §3; o backfill roda no startup só em `legacy_status IS NULL`, por bulk update, sem tocar `updated_at`.
2. Deploy do backend: o front antigo continua funcionando (status legado convertível aceito; resposta ganha campos).
3. Deploy do frontend.
4. Atualizar o workflow n8n para `stage: "APPLIED"`.
5. Os números do dashboard mudam no passo 2. O PR lista o quê: ghosting deixa de contar Rejected/Approved/arquivados e passa a ser calculado; rejeição deixa de contar Tarde demais (já não contava) e conta Ghosting-sobre-Rejected como rejeição.

## 10. Testes

- Conversor: uma linha de teste por linha da §3, mais casos de caixa/espaço.
- Resolução de escrita: as três regras da §6, incluindo 400 em registro não convertido e as operações isentas.
- Consistência: HIRED sem OFFER → 400; outcome em DRAFT ≠ WITHDREW → 400; waitingOn zerado com outcome.
- Ghosting: cada termo da fórmula isoladamente (encerrada, arquivada, rascunho, aguardando eu, 29 vs 31 dias).
- Dashboard/analytics: contagens com fixture mista (inclui não convertido, que não entra em nenhuma contagem de etapa mas entra no total).
- Gamificação/entrevistas: entrar em RECRUITER_SCREEN concede uma vez; ir de ASSESSMENT para INTERVIEW não concede de novo.
- Frontend: formulário bloqueia salvar em não convertido; board agrupa; funil.

## 11. Decisões deixadas ao builder

Nomes de classes/componentes, organização de arquivos, texto exato de mensagens de erro (em inglês na API, como hoje), layout fino do board e do formulário dentro do design system existente.

## 12. Decisões que tomei (para conferir)

- Operações isentas da exigência de etapa (§6).
- `waitingOn` nulo conta como aguardando a empresa no cálculo de ghosting.
- `Tarde demais` sem data vira DRAFT + WITHDREW.
- Sem contador novo de "vagas canceladas" no dashboard nesta entrega.
- Limite de ghosting configurável, default 30 dias.
