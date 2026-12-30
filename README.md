# micronaut-compliance-audit-ledger-service

BIAN-aligned Service Domain **compliance-audit-ledger** (Control Record: `LedgerEntry`), port `8094`.

An append-only, tamper-evident record of who did what to which resource, when. Each tenant has its own hash chain:
every entry commits to its content and to the hash of the entry before it, so altering or removing an entry
afterwards is detected and located (ADR-030, ADR-031). It is the platform's audit trail you can hand to an auditor.

## What it guarantees, and what it does not

- **Append-only.** There is no update and no delete: not in the API, not in the repository port.
- **No forks.** A unique `(organisationId, sequence)` index makes two writers racing for the same position impossible;
  the loser retries against the new head.
- **Tamper-evident, not tamper-proof.** Edit an entry, rewrite it, or delete one straight in the database and
  `integrity-check/evaluate` reports the first broken position. Someone who rewrites a chain's whole tail and recomputes
  every hash produces a chain that verifies on its own - which is why the head is **anchored outside the database** (ADR-034) and
  verification checks the chain against those anchors. The guarantee is only as strong as where the anchors live: use a write-once
  destination and keep the signing key out of the database.

## BIAN Behavior Qualifier Contract

`X-Tenant-Id` is mandatory on every call and scopes it; `X-Executor` (who recorded the entry) is mandatory on `initiate`.

### LedgerEntry - `/compliance-audit-ledger/v1`

| Behavior Qualifier | Route |
|---|---|
| initiate (append) | `POST /compliance-audit-ledger/v1/initiate` |
| retrieve | `GET /compliance-audit-ledger/v1/{id}/retrieve` |
| retrieve (collection) | `GET /compliance-audit-ledger/v1/retrieve?actor=&action=&resourceType=&resourceId=&from=&to=&limit=` |
| integrity-check/evaluate | `GET /compliance-audit-ledger/v1/integrity-check/evaluate` |
| anchor/initiate | `POST /compliance-audit-ledger/v1/anchor/initiate` |
| anchor/retrieve | `GET /compliance-audit-ledger/v1/anchor/retrieve` |

The collection answers newest first, always bounded (`limit` defaults to 100, at most 500). `from` is inclusive and
`to` exclusive, on `occurredAt`.

```bash
curl -X POST http://localhost:8094/compliance-audit-ledger/v1/initiate \
  -H "Content-Type: application/json" -H "X-Tenant-Id: <organisationId>" -H "X-Executor: platform-gateway" \
  -d '{"source":"platform-gateway","actor":"alice","action":"PUT control/deploy","resourceType":"it-asset-registry","resourceId":"<assetId>","detail":"status=204"}'
```

The response carries `sequence`, `previousHash` and `hash`.

```bash
curl http://localhost:8094/compliance-audit-ledger/v1/integrity-check/evaluate -H "X-Tenant-Id: <organisationId>"
# {"valid":true,"entriesChecked":42,"headSequence":42,"headHash":"..."}
# {"valid":false,"entriesChecked":17,"headSequence":16,"headHash":"...","firstBrokenSequence":17,"reason":"..."}
```

## Anchoring the chain head (ADR-034, ADR-035)

The chain alone cannot catch someone who rewrites an entry and recomputes every hash after it. So the head of each tenant's chain is
**anchored outside the database**: `(tenant, position, hash, time)` signed with HMAC-SHA256 under a key the database never holds,
appended to a destination the ledger's database credentials cannot rewrite. `integrity-check/evaluate` then also requires the chain to
agree with every anchor (`anchorsVerified`), which catches a rewritten tail, a truncated chain and an edited anchor store. A chain that
fails verification is never anchored (`REFUSED`).

| Setting | Env | Meaning |
|---|---|---|
| `ledger.anchor.enabled` | `LEDGER_ANCHOR_ENABLED` | off by default; `anchor/initiate` answers 503 when off |
| `ledger.anchor.directory` | `LEDGER_ANCHOR_DIRECTORY` | where anchors are appended, one `<organisationId>.jsonl` per tenant; mount a **write-once** volume here |
| `ledger.anchor.key` | `LEDGER_ANCHOR_KEY` | HMAC key (required when enabled); keep it in a secret store, never in the database |
| `ledger.anchor.sink` | `LEDGER_ANCHOR_SINK` | `file` (default) or `s3`: an S3-compatible bucket with **Object Lock**, where an anchor cannot be overwritten or deleted until its retention ends (ADR-035) |
| `ledger.anchor.s3.*` | `LEDGER_ANCHOR_S3_ENDPOINT`, `_REGION`, `_BUCKET`, `_PREFIX`, `_PATH_STYLE`, `_ACCESS_KEY`, `_SECRET_KEY`, `_RETENTION_DAYS` (3650), `_MODE` (`COMPLIANCE`) | the bucket must be created WITH Object Lock; blank keys use the standard AWS credential chain |
| `ledger.anchor.key-id`, `previous-keys-list` | `LEDGER_ANCHOR_KEY_ID` (`k1`), `LEDGER_ANCHOR_PREVIOUS_KEYS` (`id=key,...`) | name of the current key and the retired keys that only verify: rotation without losing history (`docs/runbook-anchor-key-rotation.md`) |
| `ledger.anchor.interval` | `LEDGER_ANCHOR_INTERVAL` | scheduled pass, default `1h` |

The protection is only as good as the destination: a plain directory with the same credentials is tamper-*evident* (the HMAC), not
write-once. The compose and local-stack defaults are for development only.

## Where entries come from

Anything can append. The platform gateway records every mutating request that carries a tenant when
`gateway.audit.enabled=true` (asynchronous and fail-open, ADR-032). That is API-call audit: it records that a call
was made and how it ended, not a before/after of the data.

## Data protection

The ledger is immutable, so what enters it has to be right at the door (ADR-033). It records facts about actions - tenant, an opaque actor, the masked call, the resource id, the outcome - and **never** credentials, tokens, request or response bodies, query strings, card numbers or contact data. People appear only as keyed pseudonyms (HMAC-SHA256, e.g. `login:3f2a...`): the same person always maps to the same value, but it cannot be reversed or dictionary-attacked without the key, and destroying the key is how an erasure request (LGPD / GDPR) is honoured without rewriting a hash chain.

As defence in depth the ledger itself rejects (400, naming the field, never echoing the value) any text field that contains an email address, a Luhn-valid card number (a UUID or a pseudonym is not searched for one: it can hold such digits by chance), a JWT, or a `password`/`secret`/`token`/`authorization`/`api-key` assignment. This is a set of technical safeguards that help a PCI DSS / LGPD / HIPAA programme; it is not a certification, and it cannot recognise a person's name or a clinical record - writers must send opaque identifiers for those.

## Error catalog

| Code | HTTP | Meaning |
|---|---|---|
| `ERR-LED-00404` | 404 | Entry not found (or belongs to another tenant) |
| `ERR-LED-00409` | 409 | The chain position stayed contended after the bounded retries; safe to retry |
| `ERR-LED-00503` | 503 | Anchoring is not configured on this deployment |
| `ERR-VALIDATION-00400` | 400 | Payload/header/identifier validation failure, including an entry dated in the future or one containing an email, card number, token or credential (ADR-033) |
| `ERR-INTERNAL-00500` | 500 | Unexpected technical failure |

## Build and test

```bash
./gradlew check      # unit tests, 100% line and branch coverage gate, and the Testcontainers integration suite (needs Docker)
```

The integration suite proves, against a real MongoDB, that concurrent writers cannot fork the chain and that an entry
edited or deleted in the store is caught.

## Shared code

The RFC 7807 error answers (`GlobalExceptionHandler`) and the Hash Token Registry client come from
`micronaut-thinklab-service-kit` (its ADR-006). The HTTP status of a business error is the last three digits of its
code, so a new exception needs no mapping here.

## License

Licensed under the [PolyForm Strict License 1.0.0](LICENSE): you may read and use this software for noncommercial purposes only. Modifying it, creating derivative works, redistributing it and any commercial use are not permitted without a separate written license. This software is not open source.
