# Password reset by email

**Date:** 2026-12-21  
**Status:** approved  
**Scope:** let a user set a new password from a one-time email link

## Goal

A user who forgot the password requests a reset with the account email, opens the link, and signs in with the new password.

## Decisions

- The reset request asks only for an email address.
- Mail is sent only when that email is already verified.
- The stand administrator can use this flow only after that account has a verified email. An administrator with no verified email cannot reset through the form and keeps signing in with the configured password.
- Every accepted reset request returns the same response for a known verified email, an unknown email, and an unverified email.
- The link is `{publicUrl}/reset?token=...`, single-use, and valid for 1 hour. On the stand, `publicUrl` is `https://conduit.gaegxh.tech`.
- After the password is saved, the page sends the user to sign-in. The new password is not used to open the console automatically.
- Existing JWTs are not revoked. A token already issued to another browser expires within the current 1 hour lifetime.
- Password rules stay the same as registration: 10 to 72 characters.
- Changing a verified email and signing in by email stay out of scope.

## Request flow

The sign-in page links to `/forgot-password`.

`POST /api/auth/forgot-password` accepts `{ "email": "...", "locale": "ru" | "en" }`. The endpoint is public.

- The email is trimmed and lowercased.
- A missing, blank, or malformed email returns `204` and sends nothing.
- For a syntactically valid email, the request is counted for that address. The limit is one counted request per minute and five counted requests per hour.
- A request over the limit returns `204`, sends nothing, and leaves any existing unused reset token usable.
- Otherwise the HTTP response is `204` whether or not a message was sent.
- If a user owns that email and `email_verified_at` is set, the API stores a hashed token and sends the reset message.
- A new token is issued only when the limit allows it. Issuing a token marks the previous unused reset token for that user as consumed.
- If mail sending fails, the response stays `204` and the failure is logged. The counted request still uses one slot of the limit. The issued token stays usable until it expires or a later request replaces it.
- Logs do not contain the raw token.

The request page always shows that a message was sent if a verified account uses that email. That sentence is shown after every `204`, including when the limit blocked a new message.

## Reset flow

`/reset` reads `token` from the query string and asks for the new password twice.

`POST /api/auth/reset-password` accepts `{ "token": "...", "password": "..." }`. The endpoint is public. The confirmation value stays on the page and is not sent.

- Password length is checked first. A password outside 10 to 72 characters returns `400` and does not consume the token.
- A valid token updates the password hash and consumes the token in one transaction.
- Success returns `204`.
- A missing, unknown, used, or expired token returns `400` and leaves the password unchanged.

The page then tells the user the password was updated and offers sign-in. Sign-in still uses the username and the new password.

## Token storage

Migration `V8` adds `password_reset_tokens`:

- `id` UUID primary key
- `user_id` references `users(id)`
- `token_hash` SHA-256 hex, unique
- `expires_at`
- `consumed_at` nullable
- `created_at`

The raw token is 32 random bytes, URL-safe Base64 without padding, and is never stored.

Reset requests are counted in `password_reset_sends` with `email` and `sent_at`, using the same minute and hour windows as verification mail. The count is recorded for every syntactically valid request, including addresses that do not receive mail.

## Message text

The reset message uses the locale from the reset request. The account's saved `mail_locale` is not used for this message. If the request locale is empty or unknown, the message contains both Russian and English.

- Russian subject: `Сброс пароля Conduit`
- English subject: `Reset your Conduit password`

The body contains the reset link. The sender stays `Conduit <conduit@gaegxh.tech>`.

## Interface

- Sign-in gets a "Forgot password" link to `/forgot-password`.
- `/forgot-password` asks for email and then shows that a message was sent if a verified account uses that email.
- `/reset` asks for the new password and confirmation. Mismatched passwords stay on the page and the request is not sent.
- An invalid link says the link is invalid or expired and offers a new request at `/forgot-password`.
- English and Russian labels are added for these screens.
- The frontend opens `/forgot-password` and `/reset` without requiring an existing session. Nginx already serves unknown paths through the SPA fallback.

## Errors

| Case | Result |
| --- | --- |
| Missing, malformed, unknown, or unverified email | `204`, no usable reset token |
| Administrator with no verified email | `204`, no usable reset token |
| Mail send failure | `204`, failure logged, issued token remains usable |
| Reset request over the limit | `204`, no new message, existing unused token stays usable |
| Invalid, used, or expired token | `400`, password unchanged |
| Password shorter than 10 or longer than 72 | `400`, token still usable |
| Password confirmation mismatch | Page error, request not sent |

## Testing

- Forgot-password for an unknown email returns `204` and sends nothing.
- Forgot-password for an unverified email returns `204` and sends nothing.
- Forgot-password for a verified email stores a hashed token and sends one message.
- A second forgot-password request inside one minute returns `204` and sends nothing.
- A valid reset token changes the password. The old password no longer signs in. The new password does.
- The same token fails on the second use.
- An expired token fails.
- A password outside 10 to 72 characters fails and leaves the token usable.
- A focused UI test covers the forgot-password link and the reset form.

Stand check after deploy, without restarting unrelated applications or live connectors:

- Open the reset request from the sign-in page on `https://conduit.gaegxh.tech`.
- Request a reset for a verified test account, open the message, set a new password, and sign in.

## Out of scope

- Revoking JWTs that were issued before the reset.
- Reset for an unverified email.
- Reset by username.
- Changing the account email.
- An administrator screen for setting another user's password.
- Updating the saved mail locale during a reset request.
