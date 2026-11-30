# SEALED - digital evidence chain of custody

## P1: court-service (SOAP) and the admission flow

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
