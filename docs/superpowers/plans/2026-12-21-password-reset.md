# Password Reset Implementation Plan

> **For agentic workers:** Execute inline in this session. Do not dispatch subagents. Steps use checkbox (`- [ ]`) syntax for tracking. Do not commit unless the user asks.

**Goal:** Let a user reset a forgotten password from a one-time email link and then sign in with the new password.

**Architecture:** `platform-api` stores hashed reset tokens and counts reset requests. A verified email receives `{publicUrl}/reset?token=...`. The frontend adds `/forgot-password` and `/reset`. Existing JWT lifetime stays 1 hour; sessions are not revoked.

**Tech Stack:** Java 21, Spring Boot 3.4, Flyway, React 19, Vite, Vitest.

## Global Constraints

- Request reset by email only. Response is always `204`.
- Mail only when `email_verified_at` is set.
- Token: 32 random bytes, URL-safe Base64 without padding, SHA-256 stored, single-use, 1 hour.
- Password length 10 to 72. Confirmation stays on the page.
- Limit: one counted request per minute and five per hour for a syntactically valid email. Over the limit still returns `204`.
- Request locale `ru` or `en`; unknown locale sends both languages. Saved `mail_locale` is not used.
- Sender remains `Conduit <conduit@gaegxh.tech>`.
- After a successful reset, show that the password was updated and open sign-in. Do not auto-login.
- Do not restart unrelated VPS applications or live connector runners.
- Maven: `D:\tools\apache-maven-3.9.11\bin\mvn.cmd`. Quote `-Dtest` in PowerShell and pass `-Dsurefire.failIfNoSpecifiedTests=false`.

---

### Task 1: Store reset tokens and send reset mail

**Files:**
- Create: `modules/platform-api/src/main/resources/db/migration/V8__password_reset.sql`
- Create: `modules/platform-api/src/main/java/com/diploma/platform/platformapi/auth/PasswordResetService.java`
- Modify: `modules/platform-api/src/main/java/com/diploma/platform/platformapi/mail/MailMessages.java`
- Modify: `modules/platform-api/src/main/java/com/diploma/platform/platformapi/auth/UserRepository.java`
- Test: `modules/platform-api/src/test/java/com/diploma/platform/platformapi/mail/MailMessagesTest.java`
- Test: `modules/platform-api/src/test/java/com/diploma/platform/platformapi/auth/PasswordResetServiceTest.java`

**Interfaces:**
- Produces: `PasswordResetService.tryCount(String email): boolean`, `issue(UUID userId): String`, `consume(String raw): UUID`
- Produces: `MailMessages.reset(String locale, String link)`, `MailMessages.resetSubject(String locale)`
- Produces: `UserRepository.updatePasswordHashById(UUID userId, String passwordHash)`

- [ ] Write failing mail and token tests, run them, then add migration, service, mail text, and password update by id.

Run: `D:\tools\apache-maven-3.9.11\bin\mvn.cmd -pl modules/platform-api -Dtest=MailMessagesTest,PasswordResetServiceTest -Dsurefire.failIfNoSpecifiedTests=false test`

### Task 2: Auth endpoints

**Files:**
- Modify: `modules/platform-api/src/main/java/com/diploma/platform/platformapi/auth/AuthService.java`
- Modify: `modules/platform-api/src/main/java/com/diploma/platform/platformapi/auth/AuthController.java`
- Modify: `modules/platform-api/src/main/java/com/diploma/platform/platformapi/security/SecurityConfig.java`
- Test: `modules/platform-api/src/test/java/com/diploma/platform/platformapi/auth/AuthServiceTest.java`
- Test: `modules/platform-api/src/test/java/com/diploma/platform/platformapi/auth/AuthControllerTest.java`

**Interfaces:**
- Consumes: `PasswordResetService`, `UserRepository.updatePasswordHashById`
- Produces: `AuthService.forgotPassword(String email, String locale)`, `AuthService.resetPassword(String token, String password)`
- Produces: `POST /api/auth/forgot-password` `{email, locale}` → `204`
- Produces: `POST /api/auth/reset-password` `{token, password}` → `204` or `400`

Behavior:
- Invalid, unknown, or unverified email: count only when the address is syntactically valid, send nothing, return normally.
- Verified email under the limit: issue token and send reset mail using request locale.
- Mail failure is logged without the raw token; method still returns.
- Over the limit: do not issue a token.
- Password outside 10–72 is rejected before the token is consumed.
- Valid token updates the hash and consumes the token in one transaction.

- [ ] Write failing service and controller tests, run them, then implement the endpoints and permit them without a JWT.

Run: `D:\tools\apache-maven-3.9.11\bin\mvn.cmd -pl modules/platform-api -Dtest=AuthServiceTest,AuthControllerTest,MailMessagesTest,PasswordResetServiceTest -Dsurefire.failIfNoSpecifiedTests=false test`

### Task 3: Forgot-password and reset pages

**Files:**
- Modify: `frontend/src/api/client.ts`
- Modify: `frontend/src/api/client.test.ts`
- Create: `frontend/src/auth/publicPath.ts`
- Create: `frontend/src/auth/publicPath.test.ts`
- Create: `frontend/src/auth/resetForm.ts`
- Create: `frontend/src/auth/resetForm.test.ts`
- Create: `frontend/src/pages/ForgotPasswordPage.tsx`
- Create: `frontend/src/pages/ResetPasswordPage.tsx`
- Modify: `frontend/src/pages/LoginPage.tsx`
- Modify: `frontend/src/App.tsx`
- Modify: `frontend/src/i18n/messages.ts`

**Interfaces:**
- Produces: `apiClient.forgotPassword(email, locale)`, `apiClient.resetPassword(token, password)`
- Produces: `publicAuthPath(pathname)` returning `verify`, `forgot`, `reset`, or `null`
- Produces: `resetFormError(password, confirmation)` returning a message key or `null`

- [ ] Write failing client and form tests, run them, then add the pages, sign-in link, routes, and EN/RU copy.
- [ ] Successful reset clears the local session token and opens sign-in.
- [ ] `/forgot-password` and `/reset` open without an existing session.

Run: `npm test` in `frontend`, then `npm run build`.

### Task 4: Stand deploy

- [ ] Rebuild only `platform-api` and `frontend` on the stand.
- [ ] Confirm `https://conduit.gaegxh.tech/forgot-password` and the sign-in link.
- [ ] Request a reset for a verified test account when a mailbox is available, set a new password, and sign in.
- [ ] Leave live runners and unrelated applications running.
