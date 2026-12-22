# Conduit stand mail, DNS, and HTTPS

Repeatable steps for outbound mail and `https://conduit.gaegxh.tech` on the Conduit VPS. This runbook contains no tokens, passwords, private keys, or `.env` values.

Related design: `docs/superpowers/specs/2026-12-21-email-verification-and-approval-mail-design.md`.

## Constraints

- Platform source of truth stays Postgres plus object storage. Do not deploy connectors from live git HEAD.
- Do not restart Dokploy, Traefik, sobes, or live connector runners.
- Recreate only Conduit `platform-api` and `frontend`.
- Do not publish SMTP port 25 on the public firewall.
- Existing Cloudflare A records for `panel`, `sobes`, `vpn`, `lab4`, `arena`, `dev`, and the apex stay unchanged.
- The Cloudflare API token lives on the server at `/root/dev/cloudflare.env`. Do not copy it into the repo or chat.

## 1. Outbound Postfix and OpenDKIM

Install packages on the VPS:

```bash
export DEBIAN_FRONTEND=noninteractive
echo "postfix postfix/mailname string gaegxh.tech" | debconf-set-selections
echo "postfix postfix/main_mailer_type string Internet Site" | debconf-set-selections
apt-get update
apt-get install -y postfix opendkim opendkim-tools
```

Read the Conduit Docker subnet and gateway:

```bash
docker network inspect conduit_default --format '{{range .IPAM.Config}}{{.Subnet}} {{.Gateway}}{{end}}'
```

Set Postfix with `postconf -e` using these values. Substitute the inspected subnet and gateway:

```text
myhostname = conduit.gaegxh.tech
mydomain = gaegxh.tech
myorigin = gaegxh.tech
inet_interfaces = all
inet_protocols = ipv4
mydestination = localhost
mynetworks = 127.0.0.0/8, <conduit docker subnet>, <host gateway>/32
relay_domains =
smtpd_relay_restrictions = permit_mynetworks, reject_unauth_destination
milter_default_action = accept
milter_protocol = 6
smtpd_milters = inet:127.0.0.1:8891
non_smtpd_milters = inet:127.0.0.1:8891
```

`inet_interfaces = all` lets Postfix accept mail from the host and from Docker bridges. It does not authorize a public relay: `mynetworks` is limited, and `smtpd_relay_restrictions` rejects unauthenticated destinations outside those networks.

Generate the DKIM key on the server. Selector `conduit`. Do not copy the private key off the host:

```bash
mkdir -p /etc/opendkim/keys/gaegxh.tech
opendkim-genkey -b 2048 -d gaegxh.tech -s conduit -D /etc/opendkim/keys/gaegxh.tech
chown -R opendkim:opendkim /etc/opendkim/keys
chmod 600 /etc/opendkim/keys/gaegxh.tech/conduit.private
```

Bind OpenDKIM to `127.0.0.1:8891` in `/etc/opendkim.conf` and `/etc/default/opendkim`. Point the key table at `/etc/opendkim/keys/gaegxh.tech/conduit.private`. Trust localhost, the Conduit Docker subnet, and the host gateway.

If UFW is active, confirm `25/tcp` is not allowed from the internet. Container traffic to host Postfix is filtered by UFW even when `inet_interfaces = all`. Allow TCP 25 only from Docker bridges, for example `172.18.0.0/16` and `172.17.0.0/16`. Do not add a public `25/tcp` allow rule.

Compose maps `host.docker.internal` to the Docker host gateway, which on this stand is `172.17.0.1`. Include that address in `mynetworks` together with the Conduit subnet and `172.18.0.1/32`.

Reload Postfix and OpenDKIM. Confirm listeners:

```bash
ss -lnt | grep -E ':25|:8891'
ufw status | grep -E '25|smtp' || true
```

`platform-api` submits through `host.docker.internal`, mapped by Compose `extra_hosts: host.docker.internal:host-gateway`.

## 2. Cloudflare DNS

Using the server token, create only these records on zone `gaegxh.tech`:

| Type | Name | Content | Proxy |
| --- | --- | --- | --- |
| A | `conduit.gaegxh.tech` | `185.209.222.190` | DNS only (`proxied=false`) |
| TXT | `gaegxh.tech` | `v=spf1 ip4:185.209.222.190 -all` | n/a |
| TXT | `conduit._domainkey.gaegxh.tech` | DKIM public key from `conduit.txt` | n/a |
| TXT | `_dmarc.gaegxh.tech` | `v=DMARC1; p=none; rua=mailto:admin@gaegxh.tech` | n/a |

Do not edit the existing A records. Leave DMARC at `p=none` until a received message shows SPF and DKIM pass. After that check, replace DMARC with `v=DMARC1; p=quarantine; rua=mailto:admin@gaegxh.tech`. On 2026-12-21 a diagnostic inbox received a verification message with SPF pass, valid DKIM, and DMARC pass, and the stand DMARC record was raised to `p=quarantine`.

There is no inbound mailbox for `conduit@`. `rua=mailto:admin@gaegxh.tech` is a DMARC reporting address only.

## 3. Traefik publish

Keep the existing frontend container on `conduit_default`. Attach it to the Traefik network without recreating Traefik:

```bash
docker network connect dokploy-network conduit-frontend-1
```

Write `/etc/dokploy/traefik/dynamic/conduit.yml`, modeled on `panel.yml`:

- HTTP router: `Host(\`conduit.gaegxh.tech\`)`, entryPoint `web`, middleware `redirect-to-https`
- HTTPS router: same host, entryPoint `websecure`, `certResolver: letsencrypt`
- Service backend: `http://conduit-frontend-1:80`

Do not edit other dynamic files.

On the stand, keep `/opt/conduit/docker-compose.stand.yml`:

```yaml
services:
  frontend:
    networks:
      - default
      - dokploy
networks:
  dokploy:
    external: true
    name: dokploy-network
```

Local Compose must still start without `dokploy-network`. Do not add that external network to the default `docker-compose.yml`.

## 4. Stand environment and rebuild

In `/opt/conduit/.env`, set:

- `APP_MAIL_ENABLED=true`
- `APP_MAIL_HOST=host.docker.internal`
- `APP_PUBLIC_URL=https://conduit.gaegxh.tech`
- append `https://conduit.gaegxh.tech` to `APP_CORS_ALLOWED_ORIGINS` if it is missing

Upload the email-verification sources, `docker-compose.yml` mail variables, frontend verification UI, and `docker-compose.stand.yml`. Do not replace `/opt/conduit/.env` or `docker-compose.override.yml`.

Rebuild and recreate `platform-api` and `frontend` only. On this stand the override file is required so published ports and secrets stay as they are:

```bash
cd /opt/conduit
docker compose -p conduit \
  -f docker-compose.yml \
  -f docker-compose.override.yml \
  -f docker-compose.stand.yml \
  up -d --build --no-deps platform-api frontend
```

If the new frontend container is not on `dokploy-network`, connect it again:

```bash
docker network connect dokploy-network conduit-frontend-1
```

## 5. Checks

- `https://conduit.gaegxh.tech` returns the Conduit UI.
- `http://conduit.gaegxh.tech` redirects to HTTPS.
- `http://127.0.0.1:5173` and `http://185.209.222.190:5173` still return the UI.
- `GET /verify` on the HTTPS host returns the SPA.
- Admin login still returns a token. The administrator account is exempt from email verification.
- Port 25 is closed from the public internet.
- `panel.gaegxh.tech` and `sobes.gaegxh.tech` still respond.
- Live connector runner containers stay up.

Registration mail: send only to an inbox the operator can open. If no inbox is available, confirm Postfix accepted the outbound message in mail logs and record that inbox receipt was not confirmed. Do not raise DMARC to quarantine without a received message that shows SPF and DKIM pass.

Approval mail: confirm one owner message only if a connector owned by a verified test user can reach approval without starting or stopping a live user pipeline. Otherwise record that approval mail was covered by unit tests only.

## 6. Useful log locations

```bash
journalctl -u postfix -u opendkim --since "1 hour ago"
tail -n 100 /var/log/mail.log
docker logs --tail 80 conduit-platform-api-1
```
