# How the coordinator actually runs (Hetzner, api.vylexai.com)

`.github/workflows/deploy.yml` is NOT what runs prod today (`DEPLOY_ENABLED` is off and
`/opt/vylex/coordinator` does not exist on the box). Prod is built on the server:

- Build context: `/opt/vylex` (same layout as `backend/`), image `vylex/coordinator:local`.
- Compose: `/opt/vylex/docker-compose.prod.yml` (copy in this folder), project `vylex`,
  env substitution from `/etc/vylex/coordinator.env` (secrets live only there).
- Recreate only the app: `docker compose -f docker-compose.prod.yml --env-file /etc/vylex/coordinator.env up -d --no-deps app`

This folder was synced from the live container and host on 2026-12-17 (VYLEX-28), so `backend/`
now matches what is running. Change code here first, then rsync `backend/app` to `/opt/vylex/app`.
