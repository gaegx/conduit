# Email verification and approval mail

**Date:** 2026-12-21  
**Status:** approved  
**Scope:** collect an email at registration, verify it before console access, and email the connector owner when a pipeline needs approval

## Goal

A new account proves control of its email before it can sign in. When a connector pipeline reaches approval, the owner receives one email with a link to that connector.

## Decisions

- Registration requires username, email, and password. A successful registration does not issue a session token.
- Sign-in stays username and password. The console opens only after the email is verified.
- The stand administrator account is exempt: it can sign in with no email.
- Any other existing account with no verified email must bind an email at the next sign-in. The console opens only after that email is verified.
- Outbound mail leaves the VPS through local Postfix as `Conduit <conduit@gaegxh.tech>`. There is no inbound mailbox and no public mail listener.
- Public links in mail use `https://conduit.gaegxh.tech`.
- An approval email goes only to the connector owner, and only when that owner has a verified email.
- Changing a verified email, password reset, and login by email are outside this change.

## Mail transport

Postfix and OpenDKIM run on the VPS host.

- Postfix accepts mail from localhost and from the Conduit Docker network, then delivers outbound on port 25.
- Port 25 is not published for inbound internet mail. No MX record is required.
- OpenDKIM signs messages for `gaegxh.tech`.
- `platform-api` sends through SMTP with no mailbox password. Host, port, sender, and public site URL come from stand environment variables.
- A mail failure is logged. It does not delete the account and does not roll back pipeline status.

Cloudflare DNS for `gaegxh.tech`, using the token already stored on the server:

- `A` `conduit.gaegxh.tech` → `185.209.222.190`, DNS only.
- SPF TXT on the apex authorizing this server.
- DKIM public key at `conduit._domainkey.gaegxh.tech`.
- DMARC at `_dmarc.gaegxh.tech`, starting at `p=none` for the first delivery check. After SPF and DKIM pass on a real message, raise it to `p=quarantine`.

Existing records for `panel`, `sobes`, `vpn`, `lab4`, `arena`, `dev`, and the apex stay unchanged. Reverse DNS for the server IP is set only if the VPS provider panel allows it. Missing reverse DNS is recorded as a delivery risk and does not block the feature.

## Public site

Traefik gets one new file, `conduit.yml`, for `Host(\`conduit.gaegxh.tech\`)`:

- HTTP redirects to HTTPS.
- HTTPS uses the existing Let’s Encrypt resolver.
- The backend is the Conduit frontend container.

The frontend joins the Traefik Docker network so Traefik can reach it. Other Traefik files and other applications are left as they are. `http://185.209.222.190:5173` keeps working. CORS for the browser APIs includes `https://conduit.gaegxh.tech`.

The frontend serves `/verify` and `/?connector={id}` through the existing SPA fallback.

## Account data

Migration `V7` adds to `users`:

- `email` — nullable, stored lowercase, unique when present
- `email_verified_at` — nullable timestamp
- `mail_locale` — `ru`, `en`, or null

Verification tokens are stored hashed, single-use, and expire after 24 hours. A new token invalidates the previous unused token for that user.

The administrator is the username configured as `app.auth.admin.username`. That account is not required to have an email.

## Registration and verification

`POST /api/auth/register` accepts `{ username, email, password, locale }`.

- Username and password rules stay as they are.
- Email must be a normal address and unused.
- The response is `201` without `accessToken`.
- The API sends a verification message with `https://conduit.gaegxh.tech/verify?token=...`.
- If SMTP fails, the account remains and the response says the message was not sent, so the page can offer resend.

The verify page reads the token and calls `POST /api/auth/verify`. A valid token sets `email_verified_at` and consumes the token. A reused, unknown, or expired token is rejected. The page then offers sign-in.

`POST /api/auth/login` checks the password first. A wrong password stays `401`.

- Verified user, or the administrator: `200` with `accessToken`.
- Password correct, email present, not verified: `403` with code `EMAIL_UNVERIFIED` and no token.
- Password correct, email missing, and the user is not the administrator: `403` with code `EMAIL_REQUIRED` and no token.

`POST /api/auth/bind-email` accepts `{ username, password, email, locale }` for an account that still has no email. A wrong password returns `401`. An email already used by another account returns `409`. A correct password stores the email as unverified and sends the verification message. The console stays closed until verification.

`POST /api/auth/resend-verification` accepts `{ email }`. The response is the same for a known unverified email and for an unknown email. Resend is limited to one message per minute and five messages per hour for one email.

The register page asks for email and, after success, tells the user to open the message. The login page handles the unverified and bind-email states, including resend. English and Russian labels are added for these screens.

## Approval mail

When an execution first becomes `WAITING_APPROVAL`, `platform-api` sends one message to the connector owner if `email_verified_at` is set.

The message contains the connector name, the version number, and `https://conduit.gaegxh.tech/?connector={connectorId}`. After sign-in, the console opens that connector when the signed-in user owns it.

A notification row unique to the execution prevents a second successful send for the same approval wait. If sending fails, the row stays failed and a later retry of the same transition may send once. The execution stays `WAITING_APPROVAL` either way. If the owner has no verified email, no message is sent and the reason is logged. The approval button in the console keeps working.

## Message text

Verification and approval messages use the user's saved `mail_locale`. If that value is empty, the message contains both Russian and English.

## Errors

| Case | Result |
| --- | --- |
| Register without email, invalid email, or taken email | 400 or 409, no account created for a taken email |
| Register while SMTP is down | Account created, response says the message was not sent |
| Login before verification | 403 `EMAIL_UNVERIFIED`, no token |
| Existing non-admin login with no email | 403 `EMAIL_REQUIRED`, no token |
| Wrong password | 401 |
| Verify with a bad, used, or expired token | 400, email stays unverified |
| Resend over the limit | 429 |
| Approval owner has no verified email | Pipeline waits for approval, no email |
| Approval SMTP failure | Pipeline waits for approval, failure logged |

## Testing

- Register rejects a missing or duplicate email and does not return a token.
- Login before verification returns no token.
- A valid verification token allows the next login. The same token fails on the second use.
- The administrator logs in with no email.
- A non-admin account with no email receives `EMAIL_REQUIRED`.
- The transition to `WAITING_APPROVAL` records one owner notification.
- Repeating that transition does not record a second successful notification.
- A focused UI test covers the register email field and the unverified login state.

Stand check after deploy, without restarting unrelated applications or live connectors:

- Open `https://conduit.gaegxh.tech`.
- Register a test user, receive the message, verify, and sign in.
- Drive one owned connector to approval and confirm the owner receives one message.

## Out of scope

- Inbound mailbox for `conduit@gaegxh.tech`.
- Password reset by email.
- Changing a verified email.
- Signing in with an email instead of a username.
- Copying approval mail to the administrator.
