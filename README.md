# Farol

**Monitoramento de disponibilidade para sites, APIs e serviços.** O Farol verifica seus alvos, abre incidentes quando algo falha, avisa a equipe e publica uma página de status para seus clientes.

![Java](https://img.shields.io/badge/Java-21-007396) ![Spring Boot](https://img.shields.io/badge/Spring%20Boot-4.2-6DB33F) ![Vaadin](https://img.shields.io/badge/Vaadin-25-00B4F0) ![PostgreSQL](https://img.shields.io/badge/PostgreSQL-16-4169E1) ![Docker](https://img.shields.io/badge/Docker-Compose-2496ED)

## Sumário

[Telas](#telas) · [Recursos](#recursos) · [Início rápido](#início-rápido) · [Desenvolvimento](#desenvolvimento) · [Arquitetura](#arquitetura) · [Configuração](#configuração) · [API REST](#api-rest) · [Segurança](#segurança) · [Operação](#operação)

## Telas

### Página de status pública

| Tema claro | Tema escuro |
|---|---|
| ![Página de status no tema claro](docs/telas/status-publico.png) | ![Página de status no tema escuro](docs/telas/status-publico-escuro.png) |

<sub>Dados de demonstração.</sub>

<!-- telas-app:inicio -->
<!-- telas-app:fim -->

## Recursos

| Área | O que o Farol faz |
|---|---|
| Monitoramento | HTTP(S), TCP, DNS e heartbeat (cron jobs), com intervalo e timeout por monitor e checagem imediata |
| Verificação HTTP | GET ou HEAD, status esperado e palavra-chave no corpo |
| Incidentes | Abertura após falhas consecutivas, confirmação ("Estou vendo") e resolução automática |
| Manutenção | Imediata ou agendada, sem abertura de incidentes no período |
| Alertas | E-mail e webhook (Slack, Discord, Telegram ou JSON), com reenvio automático |
| Certificado SSL | Aviso quando faltam 30, 7 e 1 dia para expirar |
| Indicadores | Uptime, latência média, p95 e histórico |
| Status público | Opcional, sem expor URLs nem causas técnicas |
| Conta | Cadastro, login e redefinição de senha (exige SMTP) |

### Tipos de monitor

| Tipo | Formato da URL |
|---|---|
| HTTP(S) | `https://exemplo.com/health` |
| TCP | `tcp://host:porta` |
| DNS | `dns://exemplo.com` |
| Heartbeat | `heartbeat://backup?period=86400` (60 s a 30 dias) |

No heartbeat, o seu job chama `GET` ou `POST /api/v1/public/heartbeat/{token}` ao rodar; o silêncio além do período é tratado como falha. O caminho secreto aparece nos detalhes do monitor.

## Início rápido

Requisitos: Docker com Docker Compose.

```bash
cp infra/.env.example infra/.env   # preencha POSTGRES_PASSWORD e SECRET_KEY
docker compose -f infra/docker-compose.yml --profile app up --build
```

Acesse **http://localhost:8080**, crie sua conta e cadastre o primeiro monitor. Em produção, defina `PUBLIC_URL` para que os links enviados por e-mail funcionem.

## Desenvolvimento

Requisitos: JDK 21+, Maven 3.9+ e Docker.

```bash
docker compose -f infra/docker-compose.yml up -d db
mvn spring-boot:run -Dspring-boot.run.profiles=dev
```

O profile `dev` traz uma chave JWT e uma senha de banco **somente para desenvolvimento** e habilita o Swagger. O compose ainda exige `infra/.env` preenchido; para usar a senha padrão do `dev`, defina `POSTGRES_PASSWORD=uptime_secret`.

### Build de produção

```bash
mvn -Pproduction clean package
SECRET_KEY="$(openssl rand -base64 48)" DATABASE_PASSWORD=... java -jar target/farol-2.0.0.jar
```

Guarde a `SECRET_KEY` e reutilize o mesmo valor a cada reinício e em todas as instâncias.

### Testes

```bash
mvn test      # testes (integração com PostgreSQL via Testcontainers; exige Docker)
mvn verify    # inclui cobertura em target/site/jacoco/index.html
```

> Se aparecer `client version 1.32 is too old` (Docker Engine 29+), crie `~/.docker-java.properties` (no Windows: `%USERPROFILE%\.docker-java.properties`) com a linha `api.version=1.44`.

### Atualizar as capturas de tela

Com a aplicação rodando localmente:

```bash
pip install playwright && playwright install chromium
python scripts/capturar_telas.py http://localhost:8080
```

O script salva login, cadastro e painel em `docs/telas/` e os insere na seção [Telas](#telas). Ele cria uma conta de demonstração, portanto use apenas em ambiente local.

## Arquitetura

Aplicação única em Java: interface Vaadin, API REST com JWT, agendador com threads virtuais e PostgreSQL com migrations Flyway. O código está em `src/main/java/com/farol`:

| Pacote | Responsabilidade |
|---|---|
| `ui` | Telas Vaadin |
| `api` | Controllers REST |
| `service` | Checagens, incidentes, alertas e regras de negócio |
| `repository` / `domain` | Persistência e entidades |
| `dto` / `config` | Contratos da API e configuração |

### Fluxo de monitoramento

1. O scheduler seleciona os monitores com intervalo vencido.
2. O `MonitorCheckRunner` executa as checagens em threads virtuais.
3. O `CheckRecorder` grava o resultado em uma transação.
4. Ao atingir `failure_threshold` falhas consecutivas (padrão 2), abre um incidente e dispara os alertas.
5. Após `recovery-threshold` sucessos seguidos (padrão 1), o incidente é resolvido.
6. Os dashboards conectados são atualizados em tempo real.

Alertas que falham são reenviados com backoff de 2 a 30 minutos, até 5 tentativas.

## Configuração

Toda a configuração é feita por variáveis de ambiente.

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
| `AUTH_REQUESTS_PER_MINUTE` | `20` | POSTs por IP/minuto nas rotas de autenticação (`0` = sem limite) |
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

| `SWAGGER_ENABLED` | `false` | Habilita o Swagger UI fora do profile `dev` |
| `SPRING_MAIL_PROPERTIES_MAIL_SMTP_STARTTLS_ENABLE` | — | `true` para usar STARTTLS no SMTP |

> **Docker Compose:** o `docker-compose.yml` repassa à aplicação apenas parte das variáveis (banco, `SECRET_KEY`, `PUBLIC_URL`, `FORWARD_HEADERS_STRATEGY` e `MAX_CONCURRENT_CHECKS`). Para usar as demais, como SMTP, retenção ou limites, adicione-as em `services.app.environment`. Definir somente em `infra/.env` não basta.

## API REST

Endpoints em `/api/v1`. A documentação interativa fica em `/swagger-ui.html`. Nas rotas protegidas, envie `Authorization: Bearer <access_token>`, obtido no login.

### Autenticação

| Método | Endpoint | Descrição |
|---|---|---|
| POST | `/auth/register` | Cadastro |
| POST | `/auth/login` | Retorna os tokens |
| POST | `/auth/refresh` | Troca o refresh token por um novo par |
| POST | `/auth/logout` | Revoga o refresh token |
| POST | `/auth/forgot-password` | Envia link de redefinição (exige SMTP) |
| POST | `/auth/reset-password` | Define nova senha: `{"token","password"}` |
| GET | `/auth/me` | Usuário autenticado |

### Monitores

| Método | Endpoint | Descrição |
|---|---|---|
| GET / POST | `/monitors` | Lista ou cria |
| PATCH / DELETE | `/monitors/{id}` | Atualiza ou remove |
| POST | `/monitors/{id}/check` | Agenda checagem imediata (202; 409 se pausado; 429 se checado há menos de 10 s) |
| POST | `/monitors/{id}/recovery-threshold?value=2` | Sucessos para resolver incidente (1 a 10) |
| POST | `/monitors/{id}/maintenance?minutes=60` | Manutenção imediata (0 encerra; máx. 7 dias) |
| POST | `/monitors/{id}/maintenance/schedule?from=…&until=…` | Agenda manutenção |
| GET | `/monitors/{id}/heartbeat` | Dados do heartbeat |
| GET | `/monitors/{id}/logs` | Verificações recentes |
| GET | `/monitors/{id}/uptime` | Disponibilidade e latência |
| GET | `/monitors/{id}/history` | Histórico agregado |
| GET | `/monitors/{id}/incidents` | Incidentes |
| POST | `/monitors/{id}/incidents/{incidentId}/ack` | Confirma incidente |

### Canais de alerta

| Método | Endpoint | Descrição |
|---|---|---|
| GET / POST | `/channels` | Lista ou cria: `{"name","type":"EMAIL\|WEBHOOK","target"}` |
| DELETE | `/channels/{id}` | Remove |
| PUT | `/monitors/{id}/channels` | Associa canais: `{"channel_ids":[...]}` |

Destinatários de e-mail precisam confirmar o endereço.

### Página de status

| Método | Endpoint | Descrição |
|---|---|---|
| GET | `/status-page` | Configuração atual |
| PUT | `/status-page` | Ativa ou atualiza (409 se o endereço já existe) |
| DELETE | `/status-page` | Desativa e torna os monitores privados |
| GET | `/public/status/{slug}` | JSON público, sem login |

A versão HTML fica em `/status/{slug}` (fora de `/api/v1`).

```bash
curl -X PUT http://localhost:8080/api/v1/status-page \
  -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -d '{"slug":"acme","title":"Acme","monitor_ids":["<id>"]}'
```

A visão pública inclui nome, estado, uptime de 30 dias, latência média (no JSON) e duração dos incidentes. URL monitorada, webhook, e-mail e causa técnica **não** são expostos. As respostas usam `Cache-Control: public, max-age=30`.

## Segurança

- **Proteção SSRF:** por padrão, monitores e webhooks que apontem para `localhost`, IPs privados, link-local (ex.: `169.254.169.254`) ou CGNAT são rejeitados no cadastro e novamente a cada checagem (incluindo cada redirect, que é seguido manualmente, até 5 saltos). Para monitorar serviços da rede interna em uma instalação própria, use `ALLOW_PRIVATE_TARGETS=true`.
- **Força bruta:** após `LOGIN_MAX_FAILURES` falhas, o e-mail fica bloqueado por `LOGIN_LOCK_MINUTES` (HTTP 429 na API). O contador é em memória, por instância.
- **Limites por conta:** `MAX_MONITORS_PER_USER` evita abuso de recursos.
- **Segredos:** `SECRET_KEY` e a senha do banco são obrigatórias; fora dos profiles `dev`/`test` a aplicação **falha na inicialização** se estiverem ausentes, fracas ou com valor de exemplo (veja `infra/.env.example`). O Postgres do `docker-compose` escuta apenas em `127.0.0.1`.
- **Rate limit por IP:** `AUTH_REQUESTS_PER_MINUTE` limita, por IP, os POSTs de login, cadastro, refresh e redefinição de senha (HTTP 429). Atrás de proxy reverso, configure `FORWARD_HEADERS_STRATEGY=web-server` para enxergar o IP real.
- **JWT:** os tokens carregam e validam `iss` (`JWT_ISSUER`). Refresh token com rotação e revogação: veja o último item.
- **Página de status pública:** é opt-in (nada é público por padrão), o texto do usuário é escapado no HTML, a resposta usa CSP restritiva e `noindex`, e endereço inexistente e desativado retornam o mesmo 404. As rotas públicas **não têm rate limit por IP** na aplicação: em produção, deixe um CDN/proxy reverso à frente (o cache de 30 s ajuda).
- **`/health` e `/metrics`** ficam em porta separada (`MANAGEMENT_PORT`, padrão 8081), que o compose não publica. Aponte o Prometheus para essa porta pela rede interna.
- **Várias instâncias:** o agendamento é feito no banco (`next_check_at` + `FOR UPDATE SKIP LOCKED`), o reenvio de alertas usa reivindicação atômica e o dashboard recebe eventos de todas as instâncias via PostgreSQL `LISTEN/NOTIFY`. Ainda são **por instância** (em memória): o limite de tentativas de login e o rate limit por IP.
- **Anti-SSRF / DNS rebinding:** as checagens e webhooks usam um cliente HTTP cujo resolvedor DNS valida todos os IPs e conecta exatamente neles (sem segunda resolução). Redirects são revalidados a cada salto.
- **Refresh token:** `POST /api/v1/auth/refresh` troca um refresh token por um novo par (rotação); reapresentar um token já usado revoga todos os tokens do usuário. `POST /api/v1/auth/logout` revoga o token. O access token (JWT, 15 min por padrão) segue stateless: a revogação vale a partir do próximo refresh.

## Operação

| Endpoint | Descrição |
|---|---|
| `:8081/health` | Verificação de saúde |
| `:8081/metrics` | Métricas Prometheus |

**Retenção:** uma rotina diária (03:17) remove, em lotes de 5.000 linhas, as checagens com mais de `RETENTION_DAYS` dias. Consultas de uptime com janela maior refletem apenas o período mantido.
