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
