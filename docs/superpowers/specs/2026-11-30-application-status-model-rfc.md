# RFC — Reavaliação dos status e transições do funil de candidaturas

- **Issue:** hugoalves-dev/SpringBoot-JobApplyTracker#108
- **Tipo:** análise / RFC. Não autoriza implementação nem migração de dados.
- **Data:** 2026-11-30
- **Base do inventário:** `main` do backend (último commit 2026-11-23), `main` do frontend React, workflow n8n `Candidaturas enviadas → Applywell` (`V8fLB09X5wjN6ZeY`).

---

## 0. Resumo executivo

1. **O vocabulário gravável hoje é só o da `V29`** (`application_statuses`, 9 nomes, case-sensitive via `existsByName`). `ApplicationStatus.java` é código morto: não é referenciado em lugar nenhum, mas os rótulos PT-BR dele ainda aparecem no Swagger (`allowableValues` de `ApplicationRequest` e `UpdateStatusRequest`) — que anuncia valores que a API **rejeita** com 400.
2. **Os nomes `ENTREVISTA_MARCADA`, `REJEITADO`, `GHOSTING`, `RH_NEGOCIACAO` etc. (nomes de constante do enum) são tratados como valores legados persistidos** em `InterviewMetricsService`, `GamificationService`, `DashboardService`, `McpAnalyticsTools` e `src/lib/interviews.ts`. Ou seja: há (ou houve) linhas com o *nome da constante* gravado, não o *displayName*. Os rótulos PT-BR (`Entrevista marcada`, `Tarde demais`…) **não são reconhecidos por nenhum consumidor** — se existirem no banco, caem no `familyOf → 'sent'` do frontend e somem das métricas.
3. **O scheduler noturno (`StaleApplicationsScheduler`) já corrompe semântica hoje**, antes de qualquer refatoração:
   - Rascunho (`status IS NULL`) sem update há 7 dias → vira **`Rejected`** (sem `previous_status`). Rascunho não enviado vira "rejeição".
   - **Qualquer** status ≠ `Ghosting` sem update há 1 mês → vira **`Ghosting`**, inclusive `Rejected`, `Approved` e registros **arquivados**. Uma rejeição de 2 meses atrás hoje é contabilizada como ghosting, e um `Approved` também.
   - Não há teste cobrindo o scheduler.
4. **A causa do incidente de 09/11 é estrutural:** o workflow n8n instrui o agente a "use a valid status from its result" de `List-Statuses`. O catálogo não tem semântica nem ordem de entrada; o LLM escolheu `Pending HR Response`. Paralelamente, `McpApplicationCreationRulesResource` diz "omit (null) for a fresh cold outreach. Use `RH` only when already in process" e `McpPromptsConfig` diz "Use status `RH` for a standard LinkedIn/HR cold outreach". **Três fontes, três semânticas diferentes para `RH`.**
5. **"Entrevista" está inflada por status:** entrar em `Pending HR Response`, `Technical Test` etc. grava linha em `interview_events` e dispara XP de "interview progress" e o prompt de confirmação de entrevista no frontend. O `interviewCount` explícito já corrige o número exibido, mas `interview_events` e gamificação continuam contando transição como entrevista.
6. **Recomendação:** antes de qualquer migração de modelo, abrir uma issue de **hotfix do scheduler** (parar de sobrescrever terminais/arquivados e parar de rejeitar rascunhos). Isso estanca a perda de informação que a própria migração depois precisaria desfazer.

---

## 1. Inventário

### 1.1 Fontes de vocabulário

| Fonte | Valores | Papel real |
|---|---|---|
| `V29__add_application_status_table.sql` (`application_statuses`) | `RH`, `Pending HR Response`, `Pending Hiring Manager Response`, `Technical Test`, `Pending Technical Test Response`, `Offer Negotiation`, `Ghosting`, `Rejected`, `Approved` | **Autoritativo para escrita** (`ApplicationService.validateStatus`), `List-Statuses`, `GET /applications/statuses`, recurso MCP `Application Statuses` |
| `entity/enums/ApplicationStatus.java` | `RH`, `Entrevista marcada`, `Fiz a RH - Aguardando Atualização`, `Fiz a Hiring Manager - Aguardando Atualização`, `Teste Técnico`, `Fiz teste Técnico - aguardando atualização`, `RH (Negociação)`, `Rejeitado`, `Tarde demais`, `Ghosting` | **Sem uso.** Só sobrevive no Swagger e nas descrições |
| Nomes de constante (`ENTREVISTA_MARCADA`, `REJEITADO`, `GHOSTING`, `RH_NEGOCIACAO`, `FIZ_*`, `TESTE_TECNICO`) | — | Lidos como "legado persistido" por métricas, dashboard, gamificação, MCP analytics, frontend `interviews.ts` |
| `NULL` + `to_send_later=true` | pseudo-status `TO_SEND_LATER` | Rascunho. API aceita `TO_SEND_LATER`/vazio e grava `NULL` |
| `previous_status` | qualquer um dos acima | Só preenchido ao entrar em `Rejected`/`Ghosting`; zerado em qualquer outra transição |
| `interview_events.old_status/new_status` | qualquer um dos acima | Histórico **parcial**: só transições que "entram" num status de entrevista |

> **Não há tabela de histórico de status completa.** `updated_at` é o único carimbo temporal, e muda em qualquer edição (nota, link, reminder). Isso limita o que a migração pode inferir — ver §5.

### 1.2 Valores persistidos (pendente — não tenho acesso ao banco de produção)

Inventário somente leitura a rodar antes de fechar a matriz:

```sql
-- Distribuição real, incluindo grafias/caixas antigas
SELECT status, to_send_later, archived, COUNT(*) AS n,
       COUNT(application_date) AS with_date,
       COUNT(previous_status) AS with_prev,
       SUM(CASE WHEN interview_scheduled THEN 1 ELSE 0 END) AS sched,
       SUM(CASE WHEN interview_count > 0 THEN 1 ELSE 0 END) AS with_interviews,
       MIN(updated_at), MAX(updated_at)
FROM job_applications
GROUP BY status, to_send_later, archived
ORDER BY n DESC;

-- De onde vieram Ghosting/Rejected
SELECT status, previous_status, COUNT(*)
FROM job_applications
WHERE previous_status IS NOT NULL OR status IN ('Ghosting','GHOSTING','Rejected','REJEITADO','Rejeitado')
GROUP BY status, previous_status ORDER BY 3 DESC;

-- Candidatos a "rejeitado pelo scheduler" (rascunho expirado): Rejected sem previous_status e sem data
SELECT COUNT(*) FROM job_applications
WHERE status = 'Rejected' AND previous_status IS NULL AND application_date IS NULL;

-- Notas que sugerem cancelamento (caso Vetta)
SELECT id, organization, status, previous_status, note FROM job_applications
WHERE note ~* '(cancel|encerr|congel|suspens|sem vaga|vaga fechada|hiring freeze)';

-- Valores fora do catálogo atual
SELECT status, COUNT(*) FROM job_applications
WHERE status IS NOT NULL AND status NOT IN (SELECT name FROM application_statuses)
GROUP BY status;
```


**Hipóteses a confirmar com esse inventário:**

- H1: existem linhas com nomes de constante (`REJEITADO`, `GHOSTING`…) — os consumidores sugerem que sim.
- H2: existem `Rejected` sem `previous_status` e sem `application_date` gerados pelo scheduler de rascunho.
- H3: existem `Ghosting` com `previous_status IN ('Rejected','Approved')` gerados pelo scheduler mensal.
- H4: existem `Ghosting` com `archived=true`.

### 1.3 Consumidores e acoplamento

| Camada | Arquivo | O que faz com status | Impacto da mudança |
|---|---|---|---|
| Escrita | `service/ApplicationService.java` | `validateStatus` contra `application_statuses`; `applyStatusChange` mantém `previous_status` só para Rejected/Ghosting; `NULL` ⇒ rascunho e zera `application_date` | Alto — ponto central de transição |
| Job | `tasks/StaleApplicationsScheduler.java` | Rascunho 7d ⇒ `Rejected`; tudo 30d ⇒ `Ghosting` | **Alto e urgente** (§0.3) |
| Métrica | `service/InterviewMetricsService.java` | Grava `interview_events` ao entrar num conjunto de 11 status | Alto — conceito "entrevista" acoplado a status |
| Gamificação | `service/GamificationService.java` | XP de interview progress por status; `OFFER_WON` por `Offer Negotiation`; conquista `GHOSTBUSTER` por `Ghosting` | Médio |
| Dashboard | `service/DashboardService.java` | `waitingResponses` = 3 status "Pending *"; rejected/ghosting por string | Alto — vira `waitingOn` |
| MCP | `mcp/tools/McpAnalyticsTools.java` | rejection/ghosting rate, `averageDaysToResponse` (usa `updated_at` — mede "última edição", não resposta), breakdown por string bruta | Médio |
| MCP | `McpApplicationTools` (`Update-Application-Status`, `Patch-Application`), `McpApplicationStatusesResource`, `McpApplicationCreationRulesResource`, `McpPromptsConfig` | Contrato "status display name"; regras divergentes para `RH` | Alto — contrato externo (ChatGPT, n8n) |
| Filtro/busca | `repository/ApplicationSpecifications.java`, `AssistantApplicationQueryService` | Igualdade exata + `LIKE` em `status` | Médio |
| Export | `service/export/ExportColumn.java` | Exporta string bruta; `NULL` ⇒ `TO_SEND_LATER` | Baixo — mas é contrato de arquivo |
| Seed | `config/FakeDataSeeder.java` | 9 valores da V29 | Baixo |
| Docs | `ApplicationRequest`, `UpdateStatusRequest` (Swagger) | `allowableValues` errado (enum morto) | Baixo, mas engana integrações hoje |
| Front | `src/types/index.ts` | `APPLICATION_STATUSES` hardcoded (fallback) | Médio |
| Front | `src/lib/statuses.ts` | 6 famílias; `Pending HR Response` ⇒ `replied` rotulado "Post-Interview"; desconhecido ⇒ `sent` silencioso | Alto — funil e board |
| Front | `src/lib/interviews.ts` | Mesmo conjunto de 11 para pedir confirmação de entrevista | Médio |
| Front | `ApplicationForm.tsx` | Default `RH` / primeiro do catálogo | Médio |
| Front | `ApplicationsBoard.tsx`, `Metrics.tsx`, `ApplicationsList.tsx`, `Exports.tsx` | Colunas/funil/filtros por status bruto ou família | Médio |
| Automação | n8n `Candidaturas enviadas → Applywell` | LLM escolhe status livre de `List-Statuses` | **Causa do incidente de 09/11** |
| Testes | 18 arquivos (backend IT/unit, front unit/e2e, `data.sql`, `mockApi.ts`) | Strings hardcoded | Custo de manutenção da migração |

---

## 2. Matriz atual vs. proposta

Modelo aprovado na issue: **etapa** (`stage`) + **pendência** (`waitingOn`) + **resultado** (`outcome`) + **atividades** + `archived` independente.

### 2.1 Status da V29 (os nove)

| Status atual | Semântica *observada no código* | Problema | Proposta | Exemplo / caso-limite |
|---|---|---|---|---|
| `RH` | Três versões: "Initial HR outreach" (enum), "já em processo" (regras MCP), "cold outreach padrão" (prompt MCP). Frontend: família `sent` = "Applied (RH)" | Nome é um ator, não uma etapa. Ambíguo entre "enviei" e "o RH falou comigo" | `stage=APPLIED` | DevScout envia 30 e-mails ⇒ `APPLIED`. DM para recrutador sem candidatura formal ⇒ ainda `APPLIED` (atividade `CONTACT_SENT`), nunca `RECRUITER_SCREEN` |
| `Pending HR Response` | Frontend: `replied`/"Post-RH"; conta como entrevista em métricas e gamificação; conta em `waitingResponses` | Confunde "esperando o RH responder minha candidatura" (= APPLIED + waiting) com "fiz a triagem e espero retorno" (= RECRUITER_SCREEN + waiting) | `APPLIED`+`waitingOn=COMPANY` **ou** `RECRUITER_SCREEN`+`waitingOn=COMPANY`, decidido por evidência | Foi o valor errado do incidente de 09/11 |
| `Pending Hiring Manager Response` | Já falou com HM, aguarda | Mistura etapa e pendência | `HIRING_MANAGER`+`waitingOn=COMPANY` | — |
| `Technical Test` | Teste recebido/em andamento | Não distingue recebido × entregue | `ASSESSMENT` (+ atividade `ASSESSMENT_RECEIVED` quando houver evidência) | — |
| `Pending Technical Test Response` | Teste entregue, aguarda | Etapa+pendência | `ASSESSMENT`+`waitingOn=COMPANY` | Não criar `ASSESSMENT_SUBMITTED` sem data |
| `Offer Negotiation` | Proposta/negociação. `OFFER_WON` na gamificação | Usado como "oferta ganha" | `stage=OFFER` | Aceite ⇒ atividade `OFFER_ACCEPTED`; recusa ⇒ `outcome=WITHDREW` (motivo `OFFER_DECLINED`) |
| `Ghosting` | Setado manualmente **ou** pelo scheduler após 30 dias sem *edição* | Terminal falso; sobrescreve terminais e arquivados; mede edição, não resposta | **Indicador calculado** (`isPossiblyGhosted`), não status nem outcome | Empresa calada 45 dias após teste ⇒ `ASSESSMENT`+`waitingOn=COMPANY`+indicador ligado. Usuário desiste ⇒ `outcome=WITHDREW` (motivo `NO_RESPONSE`) |
| `Rejected` | Rejeição **e** rascunho expirado (scheduler) **e** vaga cancelada (Vetta) | Três significados | `outcome=REJECTED` só para rejeição; cancelamento ⇒ `ROLE_CANCELLED`; rascunho expirado ⇒ volta a `DRAFT` ou `NEEDS_REVIEW` | Incompatibilidade geográfica (caso 09/11) ⇒ `REJECTED` motivo `NOT_ELIGIBLE` |
| `Approved` | Nenhum consumidor além do front (família `offer`) | Indefinido: aprovado em etapa? proposta? contratado? | `outcome=HIRED` só com contratação confirmada; senão `NEEDS_REVIEW` | — |

### 2.2 Valores legados fora da V29 (enum e nomes de constante)

| Legado | Proposta | Confiança |
|---|---|---|
| `Entrevista marcada` / `ENTREVISTA_MARCADA` | `INTERVIEW` | Determinístico para etapa; **não** criar `INTERVIEW_SCHEDULED` sem data |
| `Fiz a RH - Aguardando Atualização` / `FIZ_A_RH_…` | `RECRUITER_SCREEN`+`waitingOn=COMPANY` | Determinístico |
| `Fiz a Hiring Manager - …` / `FIZ_A_HIRING_MANAGER_…` | `HIRING_MANAGER`+`waitingOn=COMPANY` | Determinístico |
| `Teste Técnico` / `TESTE_TECNICO` | `ASSESSMENT` | Determinístico |
| `Fiz teste Técnico - …` / `FIZ_TESTE_TECNICO_…` | `ASSESSMENT`+`waitingOn=COMPANY` | Determinístico |
| `RH (Negociação)` / `RH_NEGOCIACAO` | `OFFER` só com evidência; senão `NEEDS_REVIEW` | Ambíguo (descrição: "negotiation **or** offer discussion") |
| `Rejeitado` / `REJEITADO` | `outcome=REJECTED` | Determinístico salvo nota de cancelamento |
| `Tarde demais` | `ROLE_CANCELLED` só com evidência; senão `NEEDS_REVIEW` | Ambíguo ("missed **or** closed too late") |
| `GHOSTING` | igual a `Ghosting` | — |

### 2.3 Resultado (`outcome`) — catálogo

| Chave | Rótulo PT-BR | Entra quando | Conta como rejeição pessoal? |
|---|---|---|---|
| `REJECTED` | Rejeitada | Resposta explícita negativa da empresa (inclui "não elegível") | Sim |
| `ROLE_CANCELLED` | Vaga cancelada | Empresa encerrou/congelou a vaga por motivo interno | **Não** |
| `WITHDREW` | Desisti | Candidato encerra (sem retorno, recusou proposta, perdeu interesse) | Não |
| `HIRED` | Contratado | Contratação confirmada (aceite + início/contrato) | Não |

Motivo opcional (`outcomeReason`, texto livre ou enum curto: `NOT_ELIGIBLE`, `NO_RESPONSE`, `OFFER_DECLINED`, `ROLE_FILLED`…) — fica fora do contrato estável inicialmente para não inflar o catálogo.

---

## 3. Semântica, grupos e critérios de entrada/saída

| Grupo | Etapa | Entra com evidência | Sai para |
|---|---|---|---|
| Pré-candidatura | `DRAFT` | Registro criado sem envio | `APPLIED` (envio confirmado) ou exclusão |
| Seleção | `APPLIED` | E-mail/formulário enviado, confirmação de plataforma, envio automático (DevScout). **Auto-reply "recebemos sua candidatura" não muda etapa** | `RECRUITER_SCREEN`, `HIRING_MANAGER`, `ASSESSMENT`, `INTERVIEW` (empresas pulam etapas), ou outcome |
| Seleção | `RECRUITER_SCREEN` | Contato **humano** do RH: call, mensagem pedindo disponibilidade, questionário de triagem enviado por pessoa | `HIRING_MANAGER`, `ASSESSMENT`, `INTERVIEW`, outcome |
| Seleção | `HIRING_MANAGER` | Convite/conversa com gestor da área | `ASSESSMENT`, `INTERVIEW`, `OFFER`, outcome |
| Seleção | `ASSESSMENT` | Teste/case recebido | `INTERVIEW`, `HIRING_MANAGER`, `OFFER`, outcome |
| Seleção | `INTERVIEW` | Convite para rodada de entrevistas (técnica/painel/final). Cada entrevista é **atividade** | `OFFER`, outcome |
| Proposta | `OFFER` | Proposta formal (verbal explícita ou escrita) | outcome (`HIRED`, `WITHDREW`, `REJECTED` se retirada pela empresa, `ROLE_CANCELLED`) |
| Encerramento | *(etapa congelada)* + `outcome` | Ver §2.3 | Reabertura (limpa `outcome`, registra atividade `REOPENED`) |

**Regras de transição:**

- Avanço entre etapas **pode pular** (ordem é monotônica por padrão; retrocesso permitido só com atividade explicando — ex.: empresa volta para triagem após troca de vaga). Validar como *warning*, não erro, na primeira versão: o produto é pessoal e o usuário é a fonte de verdade.
- `outcome` **não** altera `stage`. A etapa fica congelada na última conhecida — é o que permite "rejeitado em ASSESSMENT" nos relatórios.
- `DRAFT` não aceita `outcome` exceto exclusão (ou `WITHDREW` se o usuário quiser manter registro).
- `archived` é ortogonal: arquivar não encerra, encerrar não arquiva (já é a regra atual do MCP — manter).
- Nenhuma automação avança etapa só por envio ou confirmação automática. Automação de e-mail só pode: criar `APPLIED`, registrar atividade, ou propor transição para confirmação.

### 3.1 Distinção `APPLIED` × `RECRUITER_SCREEN` × `HIRING_MANAGER` (critério objetivo)

| Evento | Etapa resultante |
|---|---|
| Candidatura enviada (manual, plataforma, DevScout, e-mail) | `APPLIED` |
| Auto-reply / ATS "recebemos" / "em análise" | `APPLIED` (atividade `ACK_RECEIVED`, opcional) |
| DM ao recrutador / conexão aceita no LinkedIn | `APPLIED` (atividade; `rhAcceptedConnection` já existe) |
| Recrutador humano responde com pergunta, pedido de call, pretensão salarial | `RECRUITER_SCREEN` |
| Call de triagem realizada | `RECRUITER_SCREEN` (atividade `SCREEN_DONE`) |
| Convite para conversar com gestor/líder técnico | `HIRING_MANAGER` |

### 3.2 Entrevistas

- `INTERVIEW` é etapa; cada entrevista é atividade (`INTERVIEW_SCHEDULED{at}`, `INTERVIEW_DONE{at}`, `INTERVIEW_CANCELLED`).
- `interviewCount` passa a ser derivável de `INTERVIEW_DONE`; enquanto atividades não existirem, manter o campo explícito atual (que já é a fonte da métrica exibida).
- **Parar** de gravar `interview_events` por mudança de status. Triagem de RH com call é entrevista? Decisão sugerida: **não** para `interviewCount`; sim para "contatos humanos" em outra métrica.

### 3.3 Ghosting como indicador

```
isPossiblyGhosted = outcome IS NULL
                AND waitingOn = COMPANY
                AND lastCompanyContactAt (ou stageEnteredAt) < now - threshold(stage)
                AND followUpsSentSinceLastContact >= N
```

Thresholds iniciais sugeridos (configuráveis): `APPLIED` 21 dias, demais 10 dias úteis, `N=1`. Enquanto não houver `lastCompanyContactAt`, usar `stageEnteredAt` — **nunca** `updated_at`, que muda ao editar a nota.

---

## 4. Identificadores estáveis

| Camada | Hoje | Proposta |
|---|---|---|
| Banco | `status VARCHAR` com display name | `stage VARCHAR(32)` com chave (`APPLIED`), `outcome VARCHAR(32) NULL`, `waiting_on VARCHAR(16) NULL`, `waiting_since TIMESTAMP NULL`, `legacy_status VARCHAR(100) NULL`, `status_migration VARCHAR(16) NULL` (`MAPPED`/`NEEDS_REVIEW`) |
| Catálogo | `application_statuses(name, display_order)` | `application_stages(key, label_pt, label_en, display_order, group)` + `application_outcomes(key, label_pt, label_en, counts_as_rejection)`; ou enums Java + labels no front. **Recomendação:** enum Java (é catálogo fechado, versionado com o código) e manter tabela só se precisar de i18n server-side |
| API REST | `status: "Pending HR Response"` | `stage`, `outcome`, `waitingOn` como chaves; `status` legado continua **lido e escrito** por compat (§5.2) |
| MCP | `Update-Application-Status(status displayName)` | Novas tools `Set-Application-Stage`, `Close-Application(outcome, reason)`, `Log-Application-Activity`. `List-Statuses` passa a devolver **chave + rótulo + critério de entrada** (o texto é o que impede o LLM de chutar) |
| UI | rótulo = valor | Rótulo PT-BR vindo de mapa no front; nunca persistir rótulo |

Por que não manter display name como identificador: hoje já existem **três** grafias para o mesmo conceito (`Rejected`/`Rejeitado`/`REJEITADO`) e cada consumidor carrega sua própria lista de aliases. Chave estável elimina essa classe de bug.

---

## 5. Migração retrocompatível

### 5.0 Pré-requisito: hotfix do scheduler (issue separada)

Sem isso, cada noite gera dados que a migração terá de marcar `NEEDS_REVIEW`.

- Rascunho expirado: **não** mudar status. No máximo notificar/lembrar.
- Ghosting automático: só para `status` não terminal (`Rejected`, `Approved`, `Ghosting`, legados equivalentes) **e** `archived=false`. Melhor ainda: desligar e deixar o indicador calculado (§3.3) substituir.
- Testes de unidade para ambos os ramos.

### 5.1 Fases

1. **Inventário somente leitura** (§1.2). Saída: tabela `status × contagem × evidência disponível`.
2. **Expand:** adicionar colunas novas (nullable) + `legacy_status` (cópia exata de `status`) + `legacy_previous_status`. Não tocar em `status`.
3. **Dry run:** job/SQL que gera relatório por registro: `id, status, previous_status, destino(stage/outcome/waitingOn), regra, evidência, MAPPED|NEEDS_REVIEW`. Nenhuma escrita.
4. **Apply determinístico:** grava só linhas `MAPPED`. `NEEDS_REVIEW` ficam com colunas novas nulas e `status` intacto; UI exibe rótulo legado + badge "revisar".
5. **Dual-write:** backend escreve `status` legado **e** campos novos (mapa reverso: `stage/outcome → status` mais próximo, ex.: `ROLE_CANCELLED → Rejected` só no campo legado, para clientes antigos). Leitura passa a preferir campos novos.
6. **Migrar consumidores** (§6), na ordem: scheduler → métricas/dashboard → MCP → n8n → frontend → export.
7. **Contract:** remover dual-write e colunas legadas só quando `COUNT(status_migration='NEEDS_REVIEW')=0` e nenhum cliente usa `status` (verificar logs de MCP audit/`@AuditMcpOperation`).

Rollback: até a fase 7, `status` e `legacy_status` preservam o original; reverter = ignorar colunas novas.

### 5.2 Regras de mapeamento (dry run)

| Legado | Condição | Destino | Senão |
|---|---|---|---|
| `NULL`, `to_send_later=true`, `application_date IS NULL` | — | `DRAFT` | `NEEDS_REVIEW` (inconsistente) |
| `RH` | `application_date IS NOT NULL` | `APPLIED` | `NEEDS_REVIEW` |
| `Pending HR Response` | nota/atividade comprova contato humano | `RECRUITER_SCREEN`+`COMPANY` | Sem evidência ⇒ `NEEDS_REVIEW`. **Exceção sugerida:** registros criados pelo workflow n8n (identificáveis por auditoria MCP/`created_at` em lote) ⇒ `APPLIED` |
| `Pending Hiring Manager Response`, `FIZ_A_HIRING_MANAGER_*` | — | `HIRING_MANAGER`+`COMPANY` | — |
| `FIZ_A_RH_*` | — | `RECRUITER_SCREEN`+`COMPANY` | — |
| `Technical Test`, `TESTE_TECNICO`, `Teste Técnico` | — | `ASSESSMENT` | — |
| `Pending Technical Test Response`, `FIZ_TESTE_TECNICO_*` | — | `ASSESSMENT`+`COMPANY` | — |
| `ENTREVISTA_MARCADA`, `Entrevista marcada` | — | `INTERVIEW` | — |
| `Offer Negotiation` | — | `OFFER` | — |
| `RH_NEGOCIACAO`, `RH (Negociação)` | nota comprova oferta | `OFFER` | `NEEDS_REVIEW` |
| `Rejected`/`REJEITADO`/`Rejeitado` | `previous_status IS NULL AND application_date IS NULL` (**assinatura do scheduler de rascunho**) | `DRAFT` | — |
| idem | nota casa regex de cancelamento | `ROLE_CANCELLED`, stage = map(`previous_status`) | — |
| idem | caso geral | `REJECTED`, stage = map(`previous_status`) ou `NEEDS_REVIEW` p/ stage se desconhecido | — |
| `Ghosting`/`GHOSTING` | `previous_status` terminal (`Rejected`, `Approved`…) | Aplicar regra do `previous_status` (**desfaz o scheduler**) | — |
| idem | `previous_status` mapeável não terminal | stage = map(`previous_status`), `waitingOn=COMPANY`, sem outcome | — |
| idem | `previous_status IS NULL` | `NEEDS_REVIEW` | — |
| `Tarde demais` | evidência de vaga encerrada | `ROLE_CANCELLED` | `NEEDS_REVIEW` |
| `Approved` | evidência de contratação | `HIRED` | `NEEDS_REVIEW` |

Nunca criar: datas de contato, atividades de entrevista/teste/oferta, `waiting_since` (fica `NULL` = desconhecido), `outcome` para registro que não tinha terminal.

---

## 6. Impactos por componente

| Componente | Mudança | Risco / custo |
|---|---|---|
| `StaleApplicationsScheduler` | Hotfix (§5.0), depois substituído pelo indicador | Baixo esforço, alto ganho |
| `ApplicationService` | `applyStatusChange` ⇒ `applyStageChange`/`close`/`reopen`; dual-write; `previous_status` deixa de ser necessário (stage congelado cumpre o papel) | Médio. Cuidado com a regra "status vazio ⇒ rascunho ⇒ zera data" — hoje um PATCH com `status:null` apaga `application_date` |
| `InterviewMetricsService` | Parar de derivar entrevista de status | `interview_events` histórico fica como está (não apagar) |
| `GamificationService` | XP por **entrada em etapa** (`RECRUITER_SCREEN`+), `OFFER_WON` por `stage=OFFER`, `GHOSTBUSTER` por indicador | Idempotência: não reconceder XP em dual-write |
| `DashboardService` | `waitingResponses` = `waitingOn=COMPANY`; rejected = `outcome=REJECTED`; nova contagem `ROLE_CANCELLED` | Números do dashboard **vão mudar** — comunicar |
| `McpAnalyticsTools` | Rates por outcome; `averageDaysToResponse` precisa de atividade de contato (hoje mede `updated_at`, está errado) | Mudança de contrato de saída |
| MCP tools/resources/prompts | Novas tools; `List-Statuses` com critério; unificar regra de `RH`/`APPLIED` num lugar só | Clientes ChatGPT/n8n cacheiam descrições |
| Swagger DTOs | Corrigir `allowableValues` **já** (trivial, independe do RFC) | — |
| `ApplicationStatus.java` | Remover (código morto) | — |
| Export | Colunas `stage`, `outcome`, `waiting_on`, `legacy_status` | Arquivos antigos continuam válidos |
| Frontend `statuses.ts` | Famílias = grupos de etapa; outcome vira badge separado; `familyOf` não pode mais cair em `sent` silenciosamente | Funil muda de definição |
| Frontend `interviews.ts` | Confirmação de entrevista só ao entrar em `INTERVIEW` | — |
| Frontend board | Colunas por etapa; encerrados em coluna/filtro próprio | UX |
| Frontend form | Default `APPLIED` se tem data, `DRAFT` se não | — |
| n8n `Candidaturas enviadas → Applywell` | Trocar "use a valid status from its result" por **`stage=APPLIED` fixo**, ou, antes da migração, `status="RH"` fixo | **Fazer já** — evita repetir o 09/11 |

---

## 7. Testes a especificar

- **Scheduler:** terminal não vira Ghosting; arquivado não é tocado; rascunho não vira Rejected; idempotência entre execuções.
- **Transições:** pular etapa permitido; retrocesso gera warning; `outcome` não altera `stage`; reabrir limpa `outcome`; `DRAFT → outcome` bloqueado.
- **Dual-write:** escrever `status` legado popula novos campos e vice-versa; ida-e-volta estável.
- **Migração:** fixture com cada linha de §5.2 ⇒ destino esperado; rodar duas vezes ⇒ mesmo resultado; contagem antes = depois; `legacy_status` sempre igual ao original.
- **Importação de e-mail / n8n:** envio automático ⇒ `APPLIED`; auto-reply não avança; duplicata (empresa+recrutador+data) não cria; resposta humana gera *proposta* de transição, não transição.
- **Rejeição × cancelamento:** "a vaga foi cancelada" ⇒ `ROLE_CANCELLED`, não entra em rejection rate; "seguimos com outro candidato" ⇒ `REJECTED`.
- **Métricas:** entrar em `RECRUITER_SCREEN` não incrementa `interviewCount`; ghosting indicador usa `stageEnteredAt`, não `updated_at`.
- **Múltiplas candidaturas na mesma empresa:** são registros independentes; dedupe continua por empresa+recrutador+data (regra MCP atual).

---

## 8. Respostas às perguntas da issue

| Pergunta | Resposta |
|---|---|
| Renomear `RH`? Estado anterior? | Sim ⇒ `APPLIED`. `DRAFT` já existe de fato (`NULL`+`to_send_later`); formalizar. Prospecção (vaga salva, ainda não decidida) = `DRAFT` também; não criar terceiro estado sem demanda |
| Contato efetivo × triagem × espera × HM | §3.1 |
| Teste recebido/andamento/enviado/aguardando | Uma etapa `ASSESSMENT` + `waitingOn` + atividades. Status separados multiplicariam o catálogo por 4 em cada etapa |
| Entrevistas múltiplas | Atividades; contagem derivada (§3.2) |
| `Approved` | Ambíguo, sem consumidor ⇒ aposentar; `OFFER` (etapa) e `HIRED` (outcome) cobrem |
| Rejected × Cancelled × desistência × Ghosting | §2.3 e §3.3. Ghosting não é terminal |
| `archived` | Já é ortogonal no código; manter. Único violador hoje é o scheduler |
| Candidaturas automáticas / múltiplas na mesma empresa | `APPLIED` fixo; registros independentes |

---

## 9. Desdobramento sugerido em issues

1. **Hotfix:** scheduler não sobrescreve terminais/arquivados nem rejeita rascunhos (+ testes). *Independe do RFC.*
2. **Hotfix:** workflow n8n usa status fixo `RH` em vez de escolher do catálogo; unificar regras de `RH` em `McpApplicationCreationRulesResource`/`McpPromptsConfig`. *Independe do RFC.*
3. **Limpeza:** remover `ApplicationStatus.java`, corrigir `allowableValues` do Swagger.
4. **Inventário de produção** (§1.2) + dry run (§5.1 fases 1 e 3).
5. Expand schema + dual-write.
6. Apply determinístico + UI de `NEEDS_REVIEW`.
7. Métricas/dashboard/gamificação no novo modelo.
8. MCP v2 (tools novas, `List-Statuses` com critérios).
9. Frontend (famílias, board, funil, form).
10. Atividades (contato, teste, entrevista, oferta) + indicador de ghosting.
11. Contract (remoção do legado).

## 10. Incertezas declaradas

- Não consultei o banco de produção: todas as afirmações sobre *valores persistidos* são hipóteses (H1–H4) derivadas dos aliases que o código trata. O SQL de §1.2 resolve.
- Não verifiquei se há outros workflows n8n/GPT Actions escrevendo status além do listado; só um workflow ativo usa o Applywell MCP.
- Thresholds de ghosting (§3.3) são palpite razoável, não dado — calibrar com o inventário (tempo mediano até primeira resposta humana).
