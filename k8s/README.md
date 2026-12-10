# Kubernetes (ledgerflow/k8s/)

> **Local-only.** These manifests are for a local cluster (kind /
> minikube / Docker Desktop). There is no cloud deployment, no
> container-registry push, no Ingress, and no domain. The one-command
> local demo path is `docker compose up` from the repo root.

Deployments + Services for the two backend services. Apply with
`kubectl apply -k k8s/` (after creating the DB-password Secrets
named in the manifests).

What is here: `ledgerflow-app` (billing API, port 8080, 2 replicas)
and `metering-service` (usage ingestion, port 8081, 2 replicas),
each with liveness/readiness probes on the Actuator health endpoints,
resource requests/limits, and a ClusterIP Service. Service discovery
is DNS: the app reaches metering at `http://metering-service:8081`
(ADR 0010 — no gateway, no mesh wired).

What is deliberately NOT here: Postgres, Kafka, and Redis. In a local
cluster those are provided by the cluster itself (e.g. StatefulSets
or platform services run in the same local cluster); no managed cloud
service is used. The ConfigMap holds the addresses.
There is no Ingress in these manifests — for a local cluster, add
your own ingress in front of `ledgerflow-app:8080` if you need one;
none is provided and no domain is configured. Images are local
(`ledgerflow-app:0.1.0`, `ledgerflow-metering-service:0.1.0`): build
them locally and load them into your local cluster (e.g.
`kind load docker-image ...`); do not push them to a registry — see
the header comment in `configmap.yaml`.

## Scaling (ADR-0014)

`k8s/scaling.yaml` adds HPAs (2–6 replicas, CPU 70% / memory 80%) for
both services and PodDisruptionBudgets (`minAvailable: 1`). The
Deployments also set `terminationGracePeriodSeconds: 45` to match
`server.shutdown=graceful` — in-flight requests finish instead of
being cut off mid-write. Scaling on outbox lag (the better signal for
the relay) needs a Prometheus adapter for HPA custom metrics; that is
a documented next step in `docs/scalability.md`, not faked here.
Replicas vs Kafka partitions: billing topics have 6 partitions, so up
to 6 consumer threads can work a topic, and the outbox relay claims
rows with `FOR UPDATE SKIP LOCKED`, so relay replicas never publish
the same row.
