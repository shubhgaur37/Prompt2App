#!/usr/bin/env bash
set -euo pipefail

repo_dir="$(cd "$(dirname "$0")/.." && pwd)"
cd "$repo_dir"
compose=(docker compose -f compose/compose.yaml -f compose/observability-compose.yaml)
credentials_file=compose/grafana.env

# The main startup script separates collector startup from Grafana provisioning,
# which needs the database tables created by Spring Boot.
case "${1:-}" in
    ""|--collectors-only|--grafana-only) ;;
    *) echo "Usage: $0 [--collectors-only|--grafana-only]" >&2; exit 1 ;;
esac
if [[ "${1:-}" != "--grafana-only" ]]; then
    "${compose[@]}" up -d --wait prometheus loki tempo alloy
    # Reload the mounted configuration even when Compose reused a running Alloy container.
    curl --fail --silent --show-error --retry 10 --retry-all-errors --retry-delay 1 \
        --max-time 5 -X POST http://127.0.0.1:12345/-/reload >/dev/null
fi
if [[ "${1:-}" == "--collectors-only" ]]; then
    exit 0
fi

# Reuse a private password across restarts. Grafana only needs to read usage data.
if [[ ! -f "$credentials_file" ]]; then
    umask 077
    printf 'GRAFANA_DB_PASSWORD=%s\n' "$(openssl rand -hex 24)" > "$credentials_file"
fi
source "$credentials_file"
if [[ ! "$GRAFANA_DB_PASSWORD" =~ ^[0-9a-f]{48}$ ]]; then
    echo "Expected the generated hexadecimal password in $credentials_file." >&2
    exit 1
fi

"${compose[@]}" up -d --wait postgres
# Run after Spring Boot has created its schema. Send the password through stdin.
{
    printf "\\\\set grafana_password '%s'\n" "$GRAFANA_DB_PASSWORD"
    cat <<'SQL'
SELECT 'CREATE ROLE grafana_reader LOGIN'
WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'grafana_reader') \gexec
ALTER ROLE grafana_reader PASSWORD :'grafana_password';
GRANT CONNECT ON DATABASE prompt2app TO grafana_reader;
GRANT USAGE ON SCHEMA public TO grafana_reader;
GRANT SELECT (user_id, project_id, generation_id, invocation_order, model, prompt_tokens, completion_tokens,
              cached_tokens, cache_write_tokens, total_tokens, created_at, status, trace_id)
    ON usage_logs TO grafana_reader;
SQL
} | "${compose[@]}" exec -T postgres psql -U postgres -d prompt2app -v ON_ERROR_STOP=1

# Grafana reloads provisioning on startup; its persistent data volume stays intact.
"${compose[@]}" up -d --wait --force-recreate grafana
curl --fail --silent --show-error --retry 10 --retry-all-errors --retry-delay 1 \
    --max-time 5 http://127.0.0.1:3000/api/health >/dev/null
echo "Grafana is available at http://localhost:3000"
