# GMLC Production High-Level Design (HLD)
## Multi-Operator Interconnectable Location Gateway

---

## 1. Executive Summary

This document describes the production architecture for the GMLC (Gateway Mobile Location Centre) as a standalone Spring Boot 3.3.4 service that interconnects with multiple MNO (Mobile Network Operator) signalling domains over standard 3GPP interfaces. The GMLC serves UCC's operator-interconnectable subscriber/IoT/transaction-location tracking product.

**Key Principle**: The GMLC shares **no code, no database, no internal APIs** with any core network. It communicates exclusively over standardised 3GPP interfaces:
- **SLh/SLg** (Diameter) → HSS/MME via DRA
- **MAP** (SS7/M3UA) → HLR/MSC/SGSN via STP
- **Ngmlc_Location** (SBI/NL2) → AMF/LMF via NEF (future, NOT_BUILT)

---

## 2. Multi-Operator Signalling Architecture

### 2.1 Diameter Multi-Homing (SLh/SLg)

```
┌─────────────────────────────────────────────────────────────────┐
│                      GMLC (Single JVM)                         │
│  ┌─────────────────────────────────────────────────────────┐   │
│  │ Diameter Client Stack (jDiameter/Seagull)               │   │
│  │  • One Origin-Host/Realm per operator (configurable)    │   │
│  │  • Multiple Peer connections via single DRA             │   │
│  └─────────────────────────────────────────────────────────┘   │
└──────────────────────────┬──────────────────────────────────────┘
                           │ SCTP (port 3868)
                           ▼
┌─────────────────────────────────────────────────────────────────┐
│                     DRA (Diameter Routing Agent)               │
│  ┌─────────────┐ ┌─────────────┐ ┌─────────────┐               │
│  │ Peer: MNO-A │ │ Peer: MNO-B │ │ Peer: MNO-C │  ...          │
│  │ HSS-A       │ │ HSS-B       │ │ HSS-C       │               │
│  │ MME-A       │ │ MME-B       │ │ MME-C       │               │
│  └─────────────┘ └─────────────┘ └─────────────┘               │
└─────────────────────────────────────────────────────────────────┘
```

**Configuration per Operator:**
```yaml
# application.yml (or env vars per tenant)
diameter:
  tenants:
    mno-a:
      origin-host: gmlc.mno-a.core.local
      origin-realm: mno-a.core.local
      peer-host: dra.mno-a.core.local
      peer-port: 3868
      application-ids: [16777255, 16777291]  # SLg, SLh
    mno-b:
      origin-host: gmlc.mno-b.core.local
      origin-realm: mno-b.core.local
      peer-host: dra.mno-b.core.local
      peer-port: 3868
      application-ids: [16777255, 16777291]
```

**SCTP Association Management:**
- Single SCTP socket per DRA peer (multi-homed if DRA provides multiple IPs)
- DRA handles operator separation via **Destination-Host/Realm** AVPs in routing rules
- GMLC sends `Destination-Host=hss.mno-a.core.local` → DRA routes to MNO-A's HSS
- Heartbeat: `DWR/DWA` every 5s (configurable `GMLC_DIAMETER_WATCHDOG_MS`)

### 2.2 MAP/M3UA Multi-Operator (SS7)

```
┌─────────────────────────────────────────────────────────────────┐
│                      GMLC (Single JVM)                         │
│  ┌─────────────────────────────────────────────────────────┐   │
│  │ M3UA Stack (Mobicents/JAIN-SLEE or custom Netty)        │   │
│  │  • One Local Point Code per operator                    │   │
│  │  • Multiple ASP connections to STP                      │   │
│  └─────────────────────────────────────────────────────────┘   │
└──────────────────────────┬──────────────────────────────────────┘
                           │ M3UA/TCP (port 2905) or SCTP
                           ▼
┌─────────────────────────────────────────────────────────────────┐
│                     STP (Osmo-STP / Dialogic)                  │
│  ┌─────────────┐ ┌─────────────┐ ┌─────────────┐               │
│  │ MNO-A       │ │ MNO-B       │ │ MNO-C       │  ...          │
│  │ HLR-A (PC=1)│ │ HLR-B (PC=2)│ │ HLR-C (PC=3)│               │
│  │ MSC-A       │ │ MSC-B       │ │ MSC-C       │               │
│  └─────────────┘ └─────────────┘ └─────────────┘               │
└─────────────────────────────────────────────────────────────────┘
```

**Configuration per Operator:**
```yaml
map:
  tenants:
    mno-a:
      local-pc: 3143          # GMLC PC in MNO-A domain
      remote-pc: 3142         # STP PC for MNO-A
      routing-context: 1001   # M3UA RC for MNO-A
      mlc-number: +254700000000
      hlr-pc: 0               # 0 = route via SSN 6 at remote PC
    mno-b:
      local-pc: 3153
      remote-pc: 3152
      routing-context: 2001
      mlc-number: +254710000000
      hlr-pc: 0
```

**SCTP Association Management (Linux only):**
- Requires `lksctp-tools` kernel module and `net.sctp` sysctls
- One SCTP association per ASP (Application Server Process) in STP
- M3UA `ASPUP/ASPACTIVE` procedures per operator context
- SCTP multi-homing: bind to multiple local IPs for path redundancy

---

## 3. Tenant Isolation Model

| Layer | Isolation Mechanism |
|-------|---------------------|
| **Database** | Single PostgreSQL, `tenant_id` column on all tables (FK to `tenant` table) |
| **API Keys** | `api_client.tenant_id` FK; keys scoped to tenant |
| **Consent/CDR** | `subject_ref` = HMAC(pepper, MSISDN) per tenant |
| **Cell Plan** | `cell.tenant_id` FK; each operator imports own sites |
| **Diameter** | Per-tenant `origin-host/realm`; DRA routes by Destination-Host |
| **MAP/M3UA** | Per-tenant local PC, routing context; STP routes by DPC/OPC |
| **Capability Profile** | Per-tenant bundled or DB-stored profile |
| **Ops Console** | Operator accounts scoped to tenant via RBAC |

**Future**: Run multiple GMLC containers (one per tenant) behind a load balancer for strict network isolation.

---

## 4. SMLC / E-SMLC Connectivity

### 4.1 Current State: NOT IMPLEMENTED

| Interface | 3GPP Spec | Status | Notes |
|-----------|-----------|--------|-------|
| **Lg (MME↔SMLC)** | TS 29.171 | ❌ NOT_BUILT | MME acts as LCS client; SMLC is positioning node |
| **Lh (GMLC↔SMLC)** | TS 29.171 | ❌ NOT_BUILT | GMLC→SMLC for UE-assisted/UE-based A-GPS |
| **Lp (SMLC↔HLR/HSS)** | TS 29.002 MAP | ❌ NOT_BUILT | SMLC↔HLR for subscriber data |
| **Lg (MME↔E-SMLC/LMF)** | TS 29.572 (NRPPa) | ❌ NOT_BUILT | 5G LMF via NRPPa over NGAP |
| **NL1 (AMF↔LMF)** | TS 29.572 | ❌ NOT_BUILT | SBI service-based interface |

### 4.2 What Would Be Required

**SMLC (2G/3G/4G - LCS via RRLP/RRC):**
```
GMLC --SLh (Diameter)--> HSS --(MAP)--> MSC/SGSN --Lg (RRLP)--> SMLC
```
- GMLC sends `ProvideSubscriberLocation (PSL)` to MSC/SGSN via MAP
- MSC/SGSN forwards to SMLC via Lg (RRLP over RANAP/BSSAP+)
- SMLC computes position (GPS, OTDOA, E-CID) → returns to MSC → MAP SLR → GMLC

**E-SMLC / LMF (5G - NRPPa/LPP):**
```
GMLC --NL2 (Namf_Location)--> AMF --NRPPa--> LMF --LPP--> UE
```
- Requires 5G SBI (HTTP/2 + JSON) implementation in GMLC
- AMF acts as intermediary; LMF is the positioning node
- LPP (LTE Positioning Protocol) carried over NRPPa

### 4.3 Integration Path (Not Yet Coded)

| Component | Effort | Dependencies |
|-----------|--------|--------------|
| Diameter SLh client (GMLC→HSS) | ✅ DONE | jDiameter |
| MAP PSL/SLR (GMLC→MSC/SGSN) | ✅ DONE | M3UA/TCAP/MAP codecs |
| SMLC Lg interface (MSC↔SMLC) | ❌ NEW | RANAP/BSSAP+ stack |
| 5G SBI NL2 (GMLC↔AMF) | ❌ NEW | Spring WebFlux HTTP/2, OpenAPI |
| NRPPa/LPP codec | ❌ NEW | ASN.1 compiler (asn1c/jasn1) |
| LMF/E-SMLC simulator | ❌ NEW | For testing |

**Recommendation**: For Phase 1 production, use **cell-ID only** (already built). SMLC/E-SMLC integration is a Phase 2+ effort requiring separate positioning-node partnerships.

---

## 5. Storage Requirements

| Component | Size Estimate | Growth Model |
|-----------|---------------|--------------|
| **PostgreSQL (GMLC DB)** | 2–10 GB initial | ~50 MB / million CDRs; ~10 KB / cell |
| **CDR Retention** | Configurable | 90 days default; partition by month |
| **Cell Plan** | 10–500 MB | One row per sector (~3 cols × 3 sectors × sites) |
| **Audit/Config Logs** | 1–5 GB/year | Append-only; compress after 30 days |
| **Docker Image** | ~500 MB | `ghcr.io/ssonkokevin/gmlc:latest` |
| **PostgreSQL Image** | ~400 MB | `postgres:16` |
| **OS / Logs / Buffer** | 5–10 GB | JSON file logs (rotated) |

**Minimum VM Spec (per GMLC instance):**
| Resource | Minimum | Recommended |
|----------|---------|-------------|
| vCPU | 2 | 4 |
| RAM | 4 GB | 8 GB |
| Disk | 30 GB SSD | 100 GB SSD (NVMe) |
| Network | 1 Gbps | 10 Gbps (for SCTP multi-homing) |

**For 10 MNOs × 10M subscribers each:**
- PostgreSQL: ~50 GB (CDRs + audit + cells)
- RAM: 8 GB (Hikari pool 50, Flyway, Diameter/M3UA buffers)
- Disk: 200 GB (with WAL, backups, compressed partitions)

---

## 6. Deployment Checklist (Linux Target)

```bash
# 1. Clone and build image
git clone https://github.com/ssonkokevin/gmlc.git
cd gmlc
docker build -t ghcr.io/ssonkokevin/gmlc:latest .

# 2. Push to registry (or load on air-gapped host)
docker push ghcr.io/ssonkokevin/gmlc:latest

# 3. On Linux host: create .env.prod from template
cp .env.prod.template .env.prod
# Edit ALL values - generate secrets with:
# openssl rand -base64 32
# openssl rand -base64 32 | tr -d '\n'

# 4. Ensure core network exists
docker network ls | grep 5g-core-engine_core-net
# If not: deploy core stack first (5g-core-engine/docker-compose.yml)

# 5. Deploy GMLC
docker compose -f docker-compose.prod.yml --env-file .env.prod up -d

# 6. Verify
curl http://localhost:8082/v1/health
# {"status":"UP","database":"UP","capabilities":"UP","capabilitySource":"bundled"}

# 7. Register first admin client
curl -X POST http://localhost:8082/v1/admin/clients \
  -H "X-Admin-Key: $GMLC_ADMIN_KEY" \
  -H "Content-Type: application/json" \
  -d '{"name":"ops-console","purposes":["FLEET_MANAGEMENT"],"ratePerSecond":10,"ratePerDay":10000}'

# 8. Import cell plan (CSV)
curl -X POST "http://localhost:8082/v1/admin/cells/import?dryRun=false" \
  -H "X-Admin-Key: $GMLC_ADMIN_KEY" \
  -F "file=@cells_mno_a.csv"
```

---

## 7. Monitoring & Operations

| Metric | Source | Alert Threshold |
|--------|--------|-----------------|
| `gmlc_health_status` | `/v1/health` | ≠ UP |
| `gmlc_diameter_peer_state` | `/v1/ops/peers` | DOWN > 3 failures |
| `gmlc_map_peer_state` | `/v1/ops/peers` | DOWN > 3 failures |
| `gmlc_request_error_rate` | `/v1/ops/mix` | > 25% over 15 min |
| `gmlc_cell_gap` | `/v1/ops/alerts` | > 1 missing cell |
| `gmlc_cdr_latency_p95` | `/v1/ops/summary` | > 2000 ms |
| `postgres_connections_active` | PG `pg_stat_activity` | > 80% of pool |
| `jvm_memory_heap_used` | Micrometer/Prometheus | > 80% |

**Log Aggregation**: JSON logs → Loki/ELK via Docker logging driver.

---

## 8. Security Hardening

- All secrets in `.env.prod` (never in image, never in git)
- `GMLC_OPS_COOKIE_SECURE=true` (HTTPS only in production)
- `GMLC_SUBJECT_PEPPER` rotates annually; old pseudonyms unrecoverable
- TLS for Diameter (TLS-Diameter on port 3868) and PostgreSQL (`sslmode=verify-full`)
- M3UA over SCTP with IPsec in production (STP handles)
- API keys: SHA-256 stored, plaintext shown once at registration

---

## 9. Future Extensions (Roadmap)

| Phase | Feature | Interface | Effort |
|-------|---------|-----------|--------|
| 1 | Cell-ID location (DIAMETER+MAP) | SLh/SLg, MAP | ✅ DONE |
| 2 | 5G SBI (NL1/NL2/NL5/NL6) | Namf_Location, Nudm_UECM | 8–12 weeks |
| 3 | SMLC/E-SMLC (Lg, NRPPa, LPP) | TS 29.171, 29.572 | 12–16 weeks |
| 4 | SUPL 3.0 (SET↔SLP) | OMA-TS-ULP | 6–8 weeks |
| 5 | Multi-GMLC HA (active/active) | Shared DB + sticky sessions | 4–6 weeks |

---

**Document Version**: 1.0  
**Generated**: 2026-12-17  
**Repo**: https://github.com/ssonkokevin/gmlc