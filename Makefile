# LedgerFlow — one-command developer workflow.
# Requires: Docker + Compose, Java 21, Maven 3.9+, Node 20+.
# Local-only: `docker compose` is the demo path; there is no live deployment.
# Every target delegates to the real command — this file adds no behaviour.
# See CONTRIBUTING.md for the branching and CI rules.

.PHONY: up up-ui down logs seed demo test test-integration lint format test-frontend clean help

help: ## Show this help
	@grep -E '^[a-z-]+:.*?## ' $(MAKEFILE_LIST) | sort | awk 'BEGIN {FS = ":.*?## "}; {printf "  %-16s %s\n", $$1, $$2}'

up: ## Start Postgres, Kafka, Redis, app, Prometheus, Grafana
	docker compose up --build -d

up-ui: ## Start everything plus the Next.js dashboard (http://localhost:3002)
	docker compose --profile ui up --build -d

down: ## Stop the stack (keeps data volumes)
	docker compose down

logs: ## Follow the app logs
	docker compose logs -f app

seed: ## Load synthetic demo data (requires the stack to be up)
	psql "postgresql://ledgerflow:ledgerflow@localhost:5432/ledgerflow" -f scripts/seed-demo-data.sql

demo: ## Run the demo requests against http://localhost:8080
	./scripts/demo-curls.sh

test: ## Backend unit tests + coverage report (JaCoCo)
	./mvnw -B clean verify

test-integration: ## Integration tests (Testcontainers; needs Docker)
	./mvnw -B verify -Pintegration

lint: ## Format check (Java) — fails on drift; fix with `make format`
	./mvnw -B spotless:check

format: ## Apply formatting (Java + frontend)
	./mvnw -B spotless:apply
	cd frontend && npm run format

test-frontend: ## Frontend lint, format check, typecheck, tests
	cd frontend && npm run lint && npm run format:check && npm run typecheck && npm test

clean: ## Stop the stack and remove build output
	docker compose down
	./mvnw -B clean
	rm -rf frontend/.next
