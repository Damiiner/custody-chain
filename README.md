# SEALED: Digital Evidence Chain-of-Custody Platform

Mini-project, Architecture SOA et Services Web. Spring Boot 3.3.x, Java 17, SOAP + REST + gRPC, RabbitMQ, Docker Compose.

SEALED validates a seizure order with a (simulated) court, admits digital evidence, computes its SHA-256 fingerprint, and records every custody transfer in a hash-chained ledger. Editing an old record breaks every following hash, so tampering is detected.

**Team "Hash 5":** Amine Khiareddin, Moussa Iliasso Hassane, Mohamed Hamila, Bilel Ridene, Mohamed Taha Alaya

---

## 1. Prerequisites

| Tool | Version | Check |
|---|---|---|
| JDK | 17 | `java -version` |
| Maven | 3.9+ (running on JDK 17) | `mvn -version` |
| Docker + Docker Compose | recent | `docker --version && docker compose version` |
| Git | any | `git --version` |
| Bash, curl, openssl | any | on Windows use **Git Bash** |
| grpcurl (optional) | any | `grpcurl -version` |

> **Windows:** run every `.sh` script in **Git Bash**, not PowerShell. Run `git config --global core.autocrlf input` once so scripts keep Unix line endings.

## 2. Quick start

```bash
# 1. create local configuration (never commit .env)
cp -n .env.example .env

# 2. build and start everything
docker compose up --build

# 3. stop and delete volumes (clean restart)
docker compose down -v
```

Run all tests: `mvn verify`

Scripts (run from the repository root, in Git Bash or Linux):

```bash
./scripts/make-token.sh <investigator-id>   # prints a signed JWT
./scripts/demo.sh                           # admit a laptop image, watch PENDING -> SEALED
./scripts/tamper-demo.sh                    # edit an old ledger entry, verification fails there
./scripts/chaos-demo.sh                     # stop court-service, watch the circuit breaker
./scripts/benchmark.sh                      # 50 MB by REST multipart vs gRPC streaming
./collections/curl.sh                       # example REST calls through the gateway
./collections/grpcurl.sh                    # example gRPC calls
```

## 3. Architecture

```mermaid
flowchart TD
    C[Client web / mobile] -->|HTTPS + JWT| G[api-gateway :8080]
    G -->|REST| O[orchestrator-service :8083]
    G -.->|REST direct| E
    G -.->|REST direct| L
    O -->|SOAP| CT[court-service :8081]
    O -->|gRPC| I[integrity-service :9090]
    O -->|REST| E[evidence-service :8082]
    O -->|AMQP admission.completed| R[(RabbitMQ sealed.events)]
    E -->|AMQP custody.transferred| R
    R -->|admission.completed| E
    R -->|admission.completed + custody.transferred| L[ledger-service :8084]
    CT --- CDB[(court-db)]
    E --- EDB[(evidence-db)]
    L --- LDB[(ledger-db)]
    I --- V[(volume integrity-data)]
```

**Admission flow:** the client calls the gateway (REST + JWT), which forwards to the orchestrator. The orchestrator validates the order at court-service (SOAP), creates the evidence in evidence-service (REST), streams the file to integrity-service (gRPC), then publishes `admission.completed` on RabbitMQ. evidence-service sets the evidence to `SEALED` and ledger-service appends a ledger entry.

| Service | Protocol | Responsibility |
|---|---|---|
| api-gateway | REST | single entry point, JWT validation, routing, timeouts |
| court-service | SOAP | issue, validate and revoke seizure orders |
| evidence-service | REST | evidence items (PENDING / SEALED / REJECTED) and custody transfers |
| integrity-service | gRPC | chunked upload, SHA-256, audit trail |
| orchestrator-service | REST (facade) | admission scenario with compensation |
| ledger-service | REST + AMQP | hash-chained ledger, chain verification |

## 4. Ports

| Component | Port | Published to host | Purpose |
|---|---|---|---|
| api-gateway | 8080 | Yes | single REST entry point |
| court-service | 8081 | Yes | SOAP endpoint and WSDL (`/ws/court.wsdl`) |
| evidence-service | 8082 | No | reached through gateway and orchestrator |
| orchestrator-service | 8083 | No | reached through gateway |
| ledger-service | 8084 | No | reached through gateway |
| integrity-service | 9090 (gRPC), 8085 (Actuator) | gRPC only | grpcurl demonstrations |
| RabbitMQ | 5672 (AMQP), 15672 (management) | Management only | events and management UI |
| PostgreSQL (x3) | 5432 | No | one instance per service |

## 5. Contracts and conventions

- Contracts live in `contracts/`: `court.xsd`, `court.wsdl`, `integrity.proto`, `openapi-evidence.yaml`. They are frozen after the kickoff.
- RabbitMQ: exchange `sealed.events` (topic); routing keys `admission.completed` and `custody.transferred`.
- JWT: HS256, secret from `.env` (`JWT_SECRET`, at least 32 bytes). The gateway sets `X-Investigator-Id` from the token subject.
- Errors on REST services use RFC 7807 `ProblemDetail`.

## 6. Repository layout

```
sealed/
  api-gateway/  court-service/  evidence-service/
  integrity-service/  orchestrator-service/  ledger-service/   (each with its own Dockerfile)
  contracts/      court.xsd  court.wsdl  integrity.proto  openapi-evidence.yaml
  collections/    sealed.postman_collection.json  curl.sh  grpcurl.sh
  scripts/        make-token.sh  demo.sh  chaos-demo.sh  tamper-demo.sh  benchmark.sh
  report/         sealed-report.pdf
  .github/workflows/ci.yml
  docker-compose.yml  .env.example  .gitignore  README.md
```

## 7. Git rules

- No push to `main`. One branch per task (for example `p4/api-gateway`), a pull request, a green build, then merge.
- Buddy review: P1 reviews P2, P2 reviews P3, P3 reviews P4, P4 reviews P5, P5 reviews P1.
- At least one commit per finished task, from your own account, with a message that says what changed.
- Each person edits only their own heading in this README.

---

# Part sections

## P1: court-service and the admission flow

**court-service** (port 8081, published). Contract-first: `contracts/court.xsd` is compiled to JAXB
classes by `jaxb2-maven-plugin`; the WSDL is generated from the XSD at runtime. Operations:
`IssueSeizureOrder`, `ValidateSeizureOrder`, `RevokeSeizureOrder`. Business refusals are SOAP Faults
whose faultstring starts with `OrderNotFoundFault`, `OrderExpiredFault` or `OrderRevokedFault`, with an
`OrderFaultDetail` element (code, orderId, message). Requests are validated against the XSD.

```bash
curl -s http://localhost:8081/ws/court.wsdl | head
curl -s -H 'Content-Type: text/xml' -d '
<soapenv:Envelope xmlns:soapenv="http://schemas.xmlsoap.org/soap/envelope/" xmlns:court="urn:sealed:court:v1">
  <soapenv:Body><court:ValidateSeizureOrderRequest><court:orderId>ORD-UNKNOWN</court:orderId>
  </court:ValidateSeizureOrderRequest></soapenv:Body></soapenv:Envelope>' http://localhost:8081/ws
```

**Admission flow** (orchestrator-service, port 8083, through the gateway):
`POST /api/v1/admissions` (multipart `metadata` + `file`) runs ValidateSeizureOrder (SOAP),
creates the PENDING item (REST), streams the file in 64 KB chunks (gRPC UploadChunks), checks the hash
(gRPC VerifyHash) and publishes `admission.completed`. Answers 202 with
`Location: /api/v1/admissions/{evidenceId}`. Compensation: on an upload or verification failure the
item is set to REJECTED.

```bash
TOKEN=$(scripts/make-token.sh inv-001)
curl -i -X POST http://localhost:8080/api/v1/admissions -H "Authorization: Bearer $TOKEN" \
  -F 'metadata={"orderId":"ORD-1A2B3C4D","description":"Laptop disk image","declaredSha256":"<sha256 of the file>"};type=application/json' \
  -F 'file=@laptop.img'
curl -s http://localhost:8080/api/v1/admissions/<evidenceId> -H "Authorization: Bearer $TOKEN"
```

| Code | Meaning                                                                                                                              |
| ---- | ------------------------------------------------------------------------------------------------------------------------------------ |
| 202  | Admission done, admission.completed published; the item becomes SEALED when evidence-service consumes it                             |
| 400  | Invalid metadata                                                                                                                     |
| 401  | Missing or invalid token (gateway)                                                                                                   |
| 422  | SOAP Fault (order not found, expired or revoked) or hash mismatch (item REJECTED)                                                    |
| 503  | court-service unreachable or breaker open (Retry-After: 15), evidence-service or integrity-service unavailable, RabbitMQ unreachable |



## P2: evidence-service and events

Service REST qui gère les **preuves numériques** et les **transferts de garde**.
Il publie `custody.transferred` sur RabbitMQ et réagit à `admission.completed` pour passer une preuve à `SEALED`.

| | |
|---|---|
| Port | **8082** (non publié sur l'hôte dans le Compose du projet, accès par la gateway sur le port 8080) |
| Stack | Spring Boot 3.3.5, Java 17, PostgreSQL (`evidence-db`), RabbitMQ |
| Base de données | une base PostgreSQL dédiée, tables `evidence` et `custody_transfer` |
| Contrat | `contracts/openapi-evidence.yaml` |
| Responsable | P2 |

### Statuts d'une preuve

`PENDING` (créée) → `SEALED` (événement `admission.completed`) ou `REJECTED` (PATCH de l'orchestrateur).
`SEALED` et `REJECTED` sont définitifs.


### Variables d'environnement

| Variable | Défaut | Rôle |
|---|---|---|
| `EVIDENCE_DB_HOST` | `evidence-db` | hôte PostgreSQL (`localhost` hors Compose) |
| `EVIDENCE_DB_NAME` | `evidence` | nom de la base |
| `EVIDENCE_DB_USER` | `evidence` | utilisateur |
| `EVIDENCE_DB_PASSWORD` | vide | mot de passe (défini dans `.env`) |
| `RABBITMQ_HOST` | `localhost` | hôte RabbitMQ (`rabbitmq` dans le Compose) |
| `RABBITMQ_USER` | `sealed` | utilisateur RabbitMQ |
| `RABBITMQ_PASSWORD` | `guest` | mot de passe RabbitMQ |

### Lancer avec Docker Compose (projet complet)

```bash
cp -n .env.example .env
docker compose up --build
docker compose ps          # tous les conteneurs doivent être "healthy"
```

### Lancer seul, pour le développement

```bash
docker run -d --name evidence-db -p 5432:5432 \
  -e POSTGRES_USER=evidence -e POSTGRES_DB=evidence -e POSTGRES_PASSWORD=pass postgres:16-alpine
docker run -d --name rabbitmq -p 5672:5672 -p 15672:15672 rabbitmq:3.13-management
```

Puis, dans `evidence-service/` (PowerShell) :

```powershell
$env:EVIDENCE_DB_HOST="localhost"; $env:EVIDENCE_DB_PASSWORD="pass"
$env:RABBITMQ_HOST="localhost"; $env:RABBITMQ_USER="guest"; $env:RABBITMQ_PASSWORD="guest"
mvn spring-boot:run
```

Swagger UI : <http://localhost:8082/swagger-ui.html> (service lancé hors Compose).
Interface RabbitMQ : <http://localhost:15672> (`guest` / `guest`).

### Endpoints

| Méthode | Route | Rôle | Succès |
|---|---|---|---|
| POST | `/api/v1/evidence` | créer une preuve (en-tête `X-Investigator-Id` obligatoire) | 201 + `Location` |
| GET | `/api/v1/evidence` | lister (filtre `?status=`) | 200 |
| GET | `/api/v1/evidence/{id}` | lire une preuve | 200 |
| PATCH | `/api/v1/evidence/{id}` | modifier la description ou passer à `REJECTED` (PENDING seulement) | 200 |
| DELETE | `/api/v1/evidence/{id}` | supprimer (PENDING seulement) | 204 |
| POST | `/api/v1/evidence/{id}/transfers` | transférer la garde (preuve `SEALED` seulement) | 201 + `Location` |
| GET | `/api/v1/evidence/{id}/transfers` | historique des transferts | 200 |

Erreurs (toutes au format RFC 7807 `ProblemDetail`) :
`400` validation ou en-tête manquant, `404` identifiant inconnu, `409` état incompatible,
`503` RabbitMQ n'a pas confirmé l'événement (avec `Retry-After: 15`, le transfert est annulé).

### Exemple d'appel

Par la gateway, avec un jeton signé par `scripts/make-token.sh` :

```bash
TOKEN=$(./scripts/make-token.sh inv-1)
curl -i -X POST http://localhost:8080/api/v1/evidence \
  -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -d '{"orderId":"order-1","description":"laptop Dell","declaredSha256":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"}'
```

Réponse attendue : `201 Created`, en-tête `Location`, corps avec `"status":"PENDING"`.

En direct sur le service (développement, PowerShell) :

```powershell
$body = '{"orderId":"order-1","description":"laptop Dell","declaredSha256":"' + ("a"*64) + '"}'
Invoke-RestMethod -Method Post -Uri http://localhost:8082/api/v1/evidence `
  -Headers @{"X-Investigator-Id"="inv-1"} -ContentType "application/json" -Body $body
```

Transfert de garde (après passage à `SEALED`) :

```bash
curl -i -X POST http://localhost:8080/api/v1/evidence/<id>/transfers \
  -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -d '{"fromHolder":"inv-1","toHolder":"inv-2","reason":"analyse labo"}'
```

### Événements RabbitMQ

| Sens | Exchange | Clé de routage | File | Effet |
|---|---|---|---|---|
| Consommé | `sealed.events` (topic) | `admission.completed` | `evidence.sealed.q` | `PENDING` → `SEALED` (doublon ignoré) |
| Publié | `sealed.events` (topic) | `custody.transferred` | consommé par `ledger.q` | publié dans la transaction, avec confirmation du broker (3 tentatives) |

Format commun : `eventId`, `type`, `evidenceId`, `occurredAt`, `payload`.

### Tests

```bash
mvn test       # 10 tests unitaires (Mockito), sans Docker
mvn verify     # + 5 tests d'intégration (Testcontainers : PostgreSQL et RabbitMQ), Docker requis
```

### Exporter le contrat OpenAPI

Service lancé :

```powershell
Invoke-WebRequest http://localhost:8082/v3/api-docs.yaml -OutFile contracts/openapi-evidence.yaml
```

### Structure du code

```
sealed.evidence
├── domain/    entités JPA (Evidence, CustodyTransfer, EvidenceStatus) et repositories
├── dto/       objets d'entrée et de sortie de l'API (records validés)
├── service/   règles métier et exceptions métier
├── web/       contrôleur REST et gestion des erreurs (ProblemDetail)
├── events/    publication et écoute RabbitMQ
└── config/    topologie RabbitMQ (exchange, queues, bindings)
```


## P3: integrity-service and ledger-service

**integrity-service** (gRPC on 9090, published for grpcurl; Actuator on 8085, internal). Contract:
`contracts/integrity.proto`, package `sealed.integrity.v1`, versioned (changes inside v1 are additive only).

| RPC | Type | What it does |
|---|---|---|
| `UploadChunks` | client streaming | 64 KB chunks; SHA-256 computed while the chunks arrive; returns hash and size (streaming package, P4) |
| `VerifyHash` | unary | compares the hash recorded at upload with the declared one, without reading the file again |
| `ListAuditTrail` | server streaming | UPLOADED, VERIFIED and MISMATCH records of one evidence item (streaming package, P4) |

Status codes: `INVALID_ARGUMENT` (bad id or hash), `NOT_FOUND` (nothing uploaded), `ALREADY_EXISTS`,
`DATA_LOSS` (hash mismatch: the stored file is deleted and a MISMATCH record is written; never retried),
`DEADLINE_EXCEEDED` (every client sets a deadline), `UNAVAILABLE` (storage problem; VerifyHash may be retried).
Server reflection and `grpc.health.v1` are enabled, so grpcurl needs no `.proto` file. Files and the audit
trail live on the `integrity-data` volume (`/data`).

```bash
grpcurl -plaintext localhost:9090 list
grpcurl -plaintext -d '{"evidence_id":"<evidenceId>","declared_sha256":"<sha256>"}' \
  localhost:9090 sealed.integrity.v1.IntegrityService/VerifyHash
./collections/grpcurl.sh                        # upload a demo file, verify, wrong hash -> DataLoss, audit trail
./collections/grpcurl.sh <evidenceId> <sha256>  # verify and list an item admitted by demo.sh
```

**ledger-service** (REST on 8084, reached through the gateway). Hash-chained ledger in `ledger-db`
(table `ledger_entries`). Each entry stores its index (from 0), the event id, the event exactly as received
(`payload`, TEXT), a timestamp (`recorded_at`, ISO-8601 text), the previous hash and its own hash:
`hash = SHA-256(previous_hash + payload + recorded_at)`; entry 0 uses 64 zeros as previous hash. It consumes
`ledger.q` (bound with `#` on `sealed.events`: `admission.completed` and `custody.transferred`) with a single
exclusive consumer; a redelivered event id is skipped, a failed append is retried then requeued.

| Endpoint | Answer |
|---|---|
| `GET /api/v1/ledger/entries[?evidenceId=]` | entries in chain order |
| `GET /api/v1/ledger/entries/{index}` | one entry, 404 ProblemDetail if unknown |
| `GET /api/v1/ledger/verify` | recomputes the whole chain: `{"valid":true,"entries":3,"firstBrokenIndex":null,...}` or `{"valid":false,"firstBrokenIndex":1,"reason":"..."}` |

```bash
TOKEN=$(./scripts/make-token.sh inv-001)
curl -s http://localhost:8080/api/v1/ledger/entries -H "Authorization: Bearer $TOKEN"
curl -s http://localhost:8080/api/v1/ledger/verify  -H "Authorization: Bearer $TOKEN"
# tampering by hand (what tamper-demo.sh does), then verify answers firstBrokenIndex 1
docker compose exec ledger-db psql -U sealed -d ledgerdb \
  -c "UPDATE ledger_entries SET payload = replace(payload, 'inv-002', 'inv-999') WHERE entry_index = 1"
```

**Benchmark** (`./scripts/benchmark.sh`, stack running): the same 50 MB file by REST multipart (full admission
through the gateway) and by gRPC client streaming (`UploadChunks`, 64 KB chunks). Median of 3 runs, wall-clock
time and peak memory of the receiving container; the table is saved to `report/benchmark-results.md`.
Options: `MODE=rest|grpc`, `SIZE_MB`, `RUNS`.

**Tests:** `mvn -pl integrity-service,ledger-service -am verify` runs the unit tests (chunked SHA-256, hash
comparison, VerifyHash status codes, chain construction, tamper detection at index N) and `LedgerServiceIT`
(Testcontainers PostgreSQL and RabbitMQ; Docker required).



## P4: api-gateway, JWT and scripts
<!-- Owner: P4. Drafted from the spec (sections B3 and B7). Re-check every command once the gateway and scripts run (task A5). -->
 
**api-gateway** (Spring Cloud Gateway, port 8080, published). It is the single entry point for web and mobile clients: it validates the JWT, routes requests and enforces timeouts. The SOAP and gRPC ports are never exposed through it.
 
| Route | Target (environment variable) |
|---|---|
| `/api/v1/admissions/**` | orchestrator-service (`ORCHESTRATOR_URL`) |
| `/api/v1/evidence/**` | evidence-service (`EVIDENCE_SERVICE_URL`) |
| `/api/v1/ledger/**` | ledger-service (`LEDGER_SERVICE_URL`) |
 
**JWT security.** Tokens are HS256, signed with `JWT_SECRET` from `.env` (at least 32 bytes). A request without a valid token gets **401**. The gateway removes any `X-Investigator-Id` header sent by the client and sets it itself from the token subject, so the identity cannot be forged. There is no login endpoint: tokens come from `scripts/make-token.sh`.
 
**Timeouts.** Connect timeout 2 s on every route; response timeout 10 s, and 120 s on `/api/v1/admissions/**` because an admission includes a streamed upload. A response timeout is answered by the gateway with **504**.
 
**Get a token and call the API** (run in Git Bash or Linux, with the stack started by `docker compose up --build`):
 
```bash
TOKEN=$(./scripts/make-token.sh inv-001)     # prints only the token; inv-001 becomes the subject
curl -i http://localhost:8080/api/v1/evidence                                      # 401, no token
curl -i http://localhost:8080/api/v1/evidence -H "Authorization: Bearer $TOKEN"    # passes the gateway
```
 
**Demonstration scripts** (run from the repository root, stack running):
 
| Script | What it shows |
|---|---|
| `./scripts/demo.sh` | Issues a seizure order (SOAP), admits a laptop image through the gateway (REST + gRPC), polls the status PENDING then SEALED, and shows the ledger entry |
| `./scripts/tamper-demo.sh` | Makes custody transfers so the chain has several entries, edits one old entry directly in `ledger-db`, then calls verify: it fails at exactly the edited entry |
| `./scripts/chaos-demo.sh` | Stops court-service and keeps sending admissions: timeouts, retry, breaker OPEN, 503 fallback with `Retry-After`, then recovery after restart |
 

## P5: Docker, Compose and resilience

**Launch & clean reset** (copies placeholder secrets to git-ignored `.env`, builds all multi-stage images, starts infrastructure and services in healthcheck-gated order on `sealed-net`):

```bash
cp -n .env.example .env && docker compose up --build
# clean restart (drops DB and broker volumes)
docker compose down -v && docker compose up --build
```

**Ports and exposure** (application containers are capped at 512 MB RAM and run as non-root user `sealed`):

| Component            | Port(s)               | Published to host | Purpose                                        |
| -------------------- | --------------------- | ----------------- | ---------------------------------------------- |
| api-gateway          | 8080                  | Yes               | Single REST entry point                        |
| court-service        | 8081                  | Yes               | SOAP endpoint and WSDL                         |
| evidence-service     | 8082                  | No                | Internal (reached via gateway / orchestrator)  |
| orchestrator-service | 8083                  | No                | Internal (reached via gateway)                 |
| ledger-service       | 8084                  | No                | Internal (reached via gateway)                 |
| integrity-service    | 9090 (gRPC), 8085     | gRPC only         | grpcurl demonstrations (8085 Actuator internal)|
| rabbitmq             | 5672, 15672 (UI)      | Management only   | AMQP topic exchange `sealed.events`            |
| postgres (x3)        | 5432                  | No                | `court-db`, `evidence-db`, `ledger-db`         |

**Resilience & AMQP confirms** (`orchestrator-service`):
- `court-service` (SOAP): connect 2 s, read 3 s; Resilience4j retry (3 attempts, 500 ms -> 1 s) on I/O errors only (SOAP Faults are never retried and do not count as breaker failures); circuit breaker (window 10, min 5 calls, 50% threshold, open 15 s, 3 half-open trial calls) with 503 fallback and `Retry-After: 15`.
- `integrity-service` (gRPC): `UploadChunks` 60 s deadline (no retry); `VerifyHash` 2 s deadline, 3 retry attempts (200 ms -> 400 ms) on `UNAVAILABLE`/`DEADLINE_EXCEEDED` only.
- RabbitMQ (`admission.completed`): persistent JSON message on durable exchange `sealed.events`, 5 s broker confirm timeout, 3 attempts (200 ms -> 400 ms), 503 on failure (evidence stays `PENDING`).

Inspect the live circuit breaker state inside the orchestrator container:

```bash
docker compose exec orchestrator-service wget -qO- http://localhost:8083/actuator/circuitbreakers
```
