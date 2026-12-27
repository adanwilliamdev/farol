# Farol

**Monitoramento de disponibilidade para sites e APIs HTTP.** O Farol verifica seus endpoints, abre incidentes quando algo cai, avisa sua equipe e publica uma página de status para seus clientes.

`Java 21` `Spring Boot 4.2` `Vaadin 25` `PostgreSQL` `Docker`

## Sumário

[Telas](#telas) · [Recursos](#recursos) · [Início rápido](#início-rápido) · [Como executar](#como-executar) · [Configuração](#configuração) · [API REST](#api-rest) · [Segurança](#segurança)

## Telas

### Página de status pública

![Página de status pública do Farol, com dados de demonstração](docs/telas/status-publico.png)

Para gerar as capturas do painel, login e cadastro, suba a aplicação e rode:

```bash
pip install playwright && playwright install chromium
python scripts/capturar_telas.py http://localhost:8080
```

Depois adicione ao README as imagens salvas em `docs/telas/`.

## Recursos

| Área | O que o Farol faz |
|---|---|
| Monitoramento | Porta TCP (`tcp://host:porta`), GET ou HEAD, status esperado, palavra-chave, intervalo e timeout por monitor, checagem imediata |
| Incidentes | Abertura após falhas consecutivas e resolução automática |
| Alertas | E-mail confirmado pelo destinatário e webhook (Slack, Discord, Telegram ou JSON), com reenvio por canal |
| Certificado SSL | Alerta quando faltam 30, 7 e 1 dia para expirar |
| Indicadores | Uptime, latência média, p95 e histórico |
| Status público | Opcional, sem expor URLs nem causas técnicas |
| Operação | Várias instâncias, métricas Prometheus e verificação de saúde |

## Início rápido

```bash
cp infra/.env.example infra/.env   # preencha POSTGRES_PASSWORD e SECRET_KEY
docker compose -f infra/docker-compose.yml --profile app up --build
```

Acesse http://localhost:8080. Em produção, defina `PUBLIC_URL` para que os links de confirmação de e-mail funcionem.

## Stack e arquitetura

Aplicação única em Java: interface Vaadin, API REST com JWT, agendador com threads virtuais e PostgreSQL com migrations Flyway. O código está em `src/main/java/com/farol`, dividido em `ui`, `api`, `service`, `repository`, `domain`, `dto` e `config`.

## Como executar

### Pré-requisitos

- JDK 21 ou superior
- Maven 3.9+
- Docker e Docker Compose

### 1. Iniciar o banco de dados

```bash
docker compose -f infra/docker-compose.yml up -d db
```

### 2. Executar a aplicação

Para desenvolvimento local use o profile `dev` (traz uma chave JWT e senha de banco *somente de desenvolvimento*):

```bash
mvn spring-boot:run -Dspring-boot.run.profiles=dev
```

> Sem o profile `dev`, a aplicação **recusa subir** se `SECRET_KEY` ou `DATABASE_PASSWORD` estiverem ausentes ou com valores de exemplo.

### 3. Acessar o sistema

Abra no navegador:

**http://localhost:8080**

Crie sua conta e cadastre o primeiro endpoint para iniciar o monitoramento.

### Build de produção

```bash
mvn -Pproduction clean package
```

Executar o JAR (defina `SECRET_KEY` e `DATABASE_PASSWORD`):

```bash
SECRET_KEY="$(openssl rand -base64 48)" DATABASE_PASSWORD=... java -jar target/farol-2.0.0.jar
```

### Executar com Docker

Copie `infra/.env.example` para `infra/.env` e preencha `POSTGRES_PASSWORD` e `SECRET_KEY` (o compose não sobe sem eles).

```bash
docker compose -f infra/docker-compose.yml --profile app up --build
```

### Executar testes

```bash
mvn test
```

Os testes de integração sobem um PostgreSQL real via Testcontainers, então precisam de **Docker** em execução.

> Se aparecer `client version 1.32 is too old` (Docker Engine 29+), crie `~/.docker-java.properties` (no Windows: `%USERPROFILE%\.docker-java.properties`) com a linha `api.version=1.44`.

```bash
# (cobertura: target/site/jacoco/index.html após `mvn verify`)
```

## Configuração

A aplicação utiliza variáveis de ambiente para configuração:

| Variável | Padrão | Descrição |
|---|---|---|
| `DATABASE_URL` | `jdbc:postgresql://127.0.0.1:5433/uptime_db` | URL de conexão JDBC |
| `DATABASE_USER` | `uptime` | Usuário do banco |
| `DATABASE_PASSWORD` | — (obrigatória fora do profile `dev`) | Senha do banco |
| `SECRET_KEY` | — (obrigatória fora do profile `dev`) | Chave de assinatura JWT (mínimo 32 caracteres) |
| `JWT_ISSUER` | `farol` | Claim `iss` emitida e validada nos tokens |
| `MANAGEMENT_PORT` | `8081` | Porta de `/health` e `/metrics` (não publique na internet) |
| `REFRESH_TOKEN_EXPIRE_DAYS` | `14` | Validade do refresh token |
| `ACCESS_TOKEN_EXPIRE_MINUTES` | `15` | Validade do access token (JWT) |
| `EVENTS_PG_NOTIFY_ENABLED` | `true` | Difunde eventos do dashboard entre instâncias |
| `AUTH_REQUESTS_PER_MINUTE` | `20` | POSTs por IP/minuto em login e cadastro (`0` = sem limite) |
| `SCHEDULER_TICK_SECONDS` | `5` | Intervalo de execução do scheduler |
| `MAX_CONCURRENT_CHECKS` | `100` | Checagens simultâneas por instância |
| `FORWARD_HEADERS_STRATEGY` | `none` | `web-server` somente atrás de proxy reverso confiável |
| `NOTIFY_HTTP_TIMEOUT_SECONDS` | `5` | Timeout das notificações HTTP |
| `SMTP_FROM` | `farol@localhost` | Endereço remetente |
| `SPRING_MAIL_HOST` | — | Servidor SMTP |
| `SPRING_MAIL_PORT` | — | Porta SMTP |
| `SPRING_MAIL_USERNAME` | — | Usuário SMTP |
| `SPRING_MAIL_PASSWORD` | — | Senha SMTP |
| `PORT` | `8080` | Porta HTTP da aplicação |
| `PUBLIC_URL` | `http://localhost:8080` | Endereço público usado no link de confirmação de e-mail |
| `MAX_MONITORS_PER_USER` | `50` | Limite de monitores por conta (`0` = sem limite) |
| `RETENTION_DAYS` | `90` | Dias de histórico de checagens mantidos (`0` = nunca apagar) |
| `ALLOW_PRIVATE_TARGETS` | `false` | Permite monitores/webhooks para localhost e redes privadas (veja abaixo) |
| `LOGIN_MAX_FAILURES` | `5` | Falhas de login antes do bloqueio temporário |
| `LOGIN_LOCK_MINUTES` | `15` | Duração do bloqueio e da janela de contagem |

> **Segurança:** configure uma chave JWT forte e exclusiva em ambientes de produção. Nunca utilize credenciais padrão em ambientes públicos.

## Tipos de monitor e operação

| Recurso | Como usar |
|---|---|
| DNS | URL `dns://exemplo.com` |
| Heartbeat (cron jobs) | URL `heartbeat://backup?period=86400`; o caminho secreto aparece nos detalhes do monitor |
| Manutenção agendada | Nos detalhes do monitor ou `POST /api/v1/monitors/{id}/maintenance/schedule?from=…&until=…` |
| Confirmar incidente | Botão "Estou vendo" ou `POST /api/v1/monitors/{id}/incidents/{incidentId}/ack` |

## API REST

Canais de alerta: `GET`/`POST /api/v1/channels` (`{"name","type":"EMAIL|WEBHOOK","target"}`), `DELETE /api/v1/channels/{id}` e `PUT /api/v1/monitors/{id}/channels` (`{"channel_ids":[...]}`). E-mails precisam ser confirmados.

Documentação interativa em `/swagger-ui.html` (ligada no profile `dev`; fora dele, `SWAGGER_ENABLED=true`).

A aplicação disponibiliza endpoints REST versionados em `/api/v1`.

### Autenticação

| Método | Endpoint | Descrição |
|---|---|---|
| POST | `/api/v1/auth/register` | Cadastro de usuário |
| POST | `/api/v1/auth/login` | Autenticação e geração de token |
| POST | `/api/v1/auth/forgot-password` | Envia link de redefinição (exige SMTP) |
| POST | `/api/v1/auth/reset-password` | Define nova senha: `{"token","password"}` |
| GET | `/api/v1/auth/me` | Consultar usuário autenticado |

### Monitores

| Método | Endpoint | Descrição |
|---|---|---|
| GET | `/api/v1/monitors` | Listar monitores |
| POST | `/api/v1/monitors` | Criar monitor |
| PATCH | `/api/v1/monitors/{id}` | Atualizar configurações |
| POST | `/api/v1/monitors/{id}/check` | Agendar checagem imediata (202; 409 se pausado; 429 se checado há < 10 s) |
| DELETE | `/api/v1/monitors/{id}` | Remover monitor |
| POST | `/api/v1/monitors/{id}/recovery-threshold?value=2` | Sucessos seguidos para resolver incidente (1 a 10; padrão 1) |
| POST | `/api/v1/monitors/{id}/maintenance?minutes=60` | Não abre incidentes no período (0 encerra; máx. 7 dias) |

### Histórico e incidentes

| Método | Endpoint | Descrição |
|---|---|---|
| GET | `/api/v1/monitors/{id}/logs` | Consultar verificações recentes |
| GET | `/api/v1/monitors/{id}/uptime` | Consultar disponibilidade e latência |
| GET | `/api/v1/monitors/{id}/history` | Consultar histórico agregado |
| GET | `/api/v1/monitors/{id}/incidents` | Consultar incidentes |

### Autenticação (tokens)

| Método | Endpoint | Descrição |
|---|---|---|
| POST | `/api/v1/auth/refresh` | Troca o refresh token por um novo par (rotação) |
| POST | `/api/v1/auth/logout` | Revoga o refresh token |

### Página de status pública

| Método | Endpoint | Descrição |
|---|---|---|
| GET | `/api/v1/status-page` | Configuração atual (autenticado) |
| PUT | `/api/v1/status-page` | Ativa/atualiza: `{"slug","title","monitor_ids":[...]}` (409 se o endereço já existe) |
| DELETE | `/api/v1/status-page` | Desativa e torna todos os monitores privados |
| GET | `/api/v1/public/status/{slug}` | Visão pública em JSON (**sem login**) |
| GET | `/status/{slug}` | Visão pública em HTML (**sem login**) |

Exemplo: `curl -X PUT /api/v1/status-page -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" -d '{"slug":"acme","title":"Acme","monitor_ids":["<id>"]}'`

A visão pública só inclui nome, estado, uptime (30 dias), latência média e duração dos incidentes. URL monitorada, webhook, e-mail e a causa técnica dos incidentes **não** são expostos. Respostas têm `Cache-Control: public, max-age=30`.

### Observabilidade

| Endpoint | Descrição |
|---|---|
| `:8081/health` | Verificação de saúde da aplicação |
| `:8081/metrics` | Métricas para Prometheus |

**Autenticação da API:**

O login retorna um `access_token`, utilizado nas requisições protegidas:

```http
Authorization: Bearer <access_token>
```

## Detecção e gerenciamento de incidentes

O mecanismo de monitoramento utiliza verificações automatizadas e um sistema de tolerância a falhas para evitar notificações causadas por instabilidades momentâneas.

**Fluxo de monitoramento:**

1. O scheduler identifica os monitores cujo intervalo individual de execução venceu.
2. O `MonitorCheckRunner` executa a requisição HTTP utilizando threads virtuais.
3. O resultado da verificação é persistido pelo `CheckRecorder`, dentro de uma transação.
4. O monitor é considerado indisponível somente após atingir o limite configurado de falhas consecutivas (`failure_threshold`).
5. Ao confirmar uma queda, o sistema abre automaticamente um incidente e dispara as notificações configuradas.
6. Quando uma nova verificação retorna sucesso, o monitor volta ao estado operacional e o incidente é resolvido automaticamente.
7. Os eventos são publicados para atualizar os dashboards conectados em tempo real.

## Indicadores de monitoramento

O sistema acompanha indicadores importantes para análise de disponibilidade e desempenho:

- **Uptime:** percentual de disponibilidade de cada endpoint.
- **Latência média:** tempo médio de resposta das verificações.
- **P95:** percentil 95 da latência.
- **Método e palavra-chave:** `http_method` (`GET`/`HEAD`) e `expected_keyword` (o corpo, até 1 MiB, precisa conter o texto; exige `GET`).
- **Notificações:** webhook em formato nativo para Slack, Discord e Telegram (JSON genérico nos demais) e e-mail. Alertas que falham são reenviados (backoff de 2 a 30 min, até 5 tentativas).
- **Status HTTP:** comparação entre o código recebido com o esperado para o monitor. Se o esperado for 3xx, o redirect não é seguido.

## Segurança

- **Proteção SSRF:** por padrão, monitores e webhooks que apontem para `localhost`, IPs privados, link-local (ex.: `169.254.169.254`) ou CGNAT são rejeitados no cadastro e novamente a cada checagem (incluindo cada redirect, que é seguido manualmente, até 5 saltos). Para monitorar serviços da rede interna em uma instalação própria, use `ALLOW_PRIVATE_TARGETS=true`.
- **Força bruta:** após `LOGIN_MAX_FAILURES` falhas, o e-mail fica bloqueado por `LOGIN_LOCK_MINUTES` (HTTP 429 na API). O contador é em memória, por instância.
- **Limites por conta:** `MAX_MONITORS_PER_USER` evita abuso de recursos.
- **Segredos:** `SECRET_KEY` e a senha do banco são obrigatórias; fora dos profiles `dev`/`test` a aplicação **falha na inicialização** se estiverem ausentes, fracas ou com valor de exemplo (veja `infra/.env.example`). O Postgres do `docker-compose` escuta apenas em `127.0.0.1`.
- **Rate limit por IP:** `AUTH_REQUESTS_PER_MINUTE` limita login e cadastro por IP (HTTP 429). Atrás de proxy reverso, configure `FORWARD_HEADERS_STRATEGY=web-server` para enxergar o IP real.
- **JWT:** os tokens carregam e validam `iss` (`JWT_ISSUER`). Refresh token com rotação e revogação: veja abaixo.
- **Página de status pública:** é opt-in (nada é público por padrão), o texto do usuário é escapado no HTML, a resposta usa CSP restritiva e `noindex`, e endereço inexistente e desativado retornam o mesmo 404. As rotas públicas **não têm rate limit por IP** na aplicação: em produção, deixe um CDN/proxy reverso à frente (o cache de 30 s ajuda).
- **`/health` e `/metrics`** ficam em porta separada (`MANAGEMENT_PORT`, padrão 8081), que o compose não publica. Aponte o Prometheus para essa porta pela rede interna.
- **Várias instâncias:** o agendamento é feito no banco (`next_check_at` + `FOR UPDATE SKIP LOCKED`), o reenvio de alertas usa reivindicação atômica e o dashboard recebe eventos de todas as instâncias via PostgreSQL `LISTEN/NOTIFY`. Ainda são **por instância** (em memória): o limite de tentativas de login e o rate limit por IP.
- **Anti-SSRF / DNS rebinding:** as checagens e webhooks usam um cliente HTTP cujo resolvedor DNS valida todos os IPs e conecta exatamente neles (sem segunda resolução). Redirects são revalidados a cada salto.
- **Refresh token:** `POST /api/v1/auth/refresh` troca um refresh token por um novo par (rotação); reapresentar um token já usado revoga todos os tokens do usuário. `POST /api/v1/auth/logout` revoga o token. O access token (JWT, 15 min por padrão) segue stateless: a revogação vale a partir do próximo refresh.

## Retenção de dados

Uma rotina diária (03:17) remove, em lotes de 5.000 linhas, as checagens com mais de `RETENTION_DAYS` dias. Consultas de uptime com janela maior que a retenção refletem apenas o período mantido.
