# Email Verification and Approval Mail Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Require a verified email before console access, and email the connector owner once when a pipeline waits for approval.

**Architecture:** `platform-api` stores email state and hashed verification tokens in Postgres, sends mail through a `MailTransport` interface, and notifies the owner when an execution first becomes `WAITING_APPROVAL`. The VPS runs outbound-only Postfix plus OpenDKIM as `Conduit <conduit@gaegxh.tech>`. Traefik publishes the existing frontend at `https://conduit.gaegxh.tech`.

**Tech Stack:** Java 21, Spring Boot 3.4.4, Spring Mail, Flyway, PostgreSQL, React 19, Vitest, Postfix, OpenDKIM, Cloudflare DNS, Traefik.

## Global Constraints

- Spec: `docs/superpowers/specs/2026-12-21-email-verification-and-approval-mail-design.md`
- Registration body is `{ username, email, password, locale }` and returns `201` without `accessToken`.
- Login stays username and password. Wrong password stays `401`.
- Unverified login returns `403` with code `EMAIL_UNVERIFIED`. Non-admin login with no email returns `403` with code `EMAIL_REQUIRED`.
- The administrator is `app.auth.admin.username` and may sign in with no email.
- Verification links are `https://conduit.gaegxh.tech/verify?token=...`, single-use, 24 hours, stored as SHA-256 hashes.
- Approval links are `https://conduit.gaegxh.tech/?connector={connectorId}` and go only to the owner with `email_verified_at` set.
- Sender is `Conduit <conduit@gaegxh.tech>`. No inbound mailbox. Do not publish port 25.
- Do not commit unless the user asks. Skip every commit step until then.
- Do not print secrets, Cloudflare tokens, DKIM private keys, or mailbox passwords.
- Do not restart Dokploy, Traefik, sobes, or live connector runners. Recreate only Conduit services that must pick up the change.
- Local unit tests: `mvn -pl modules/platform-api -am test "-Dtest=ClassName"`. Quote the `-Dtest` value in PowerShell.
- Integration tests need Docker. If local Docker is unavailable, run them on the VPS build or record that they were not run locally.
- Platform digest remains the runtime source of truth. GitHub stays export/import only.

## File structure

- Create `modules/platform-api/src/main/resources/db/migration/V7__email_verification.sql` — email columns, token table, send log, approval notification table.
- Modify `UserAccount`, `UserRepository`, `AdminUserSeeder` and their tests — load and store email fields.
- Create `auth/EmailVerificationService.java` — issue, hash, consume, and rate-limit verification tokens.
- Modify `AuthService`, `AuthController`, `SecurityConfig` — register, verify, login gates, bind, resend.
- Create `mail/MailTransport.java`, `mail/SmtpMailTransport.java`, `mail/MailMessages.java` — send and render mail.
- Create `pipeline/ApprovalMailService.java` — one owner notification per waiting execution.
- Modify `PipelineService` — call approval mail after the status write.
- Modify frontend `client.ts`, `RegisterPage.tsx`, `LoginPage.tsx`, `App.tsx`, `messages.ts` — email UI, verify page, connector deep link.
- Create `frontend/src/pages/VerifyPage.tsx` and `frontend/src/auth/authGate.ts`.
- Modify `docker-compose.yml` and `application.yml` — mail host, public URL, CORS origin.
- Stand only: Postfix, OpenDKIM, Cloudflare records, `/etc/dokploy/traefik/dynamic/conduit.yml`, `/opt/conduit/.env`.
- Create `docs/runbooks/conduit-mail-and-https.md` — repeatable stand steps without secrets.

---

### Task 1: Store email state

**Files:**
- Create: `modules/platform-api/src/main/resources/db/migration/V7__email_verification.sql`
- Modify: `modules/platform-api/src/main/java/com/diploma/platform/platformapi/auth/UserAccount.java`
- Modify: `modules/platform-api/src/main/java/com/diploma/platform/platformapi/auth/UserRepository.java`
- Modify: `modules/platform-api/src/main/java/com/diploma/platform/platformapi/auth/AdminUserSeeder.java`
- Modify: `modules/platform-api/src/test/java/com/diploma/platform/platformapi/auth/AuthServiceTest.java`
- Modify: `modules/platform-api/src/test/java/com/diploma/platform/platformapi/auth/AdminUserSeederTest.java`
- Test: `modules/platform-api/src/test/java/com/diploma/platform/platformapi/auth/UserRepositoryEmailTest.java`

**Interfaces:**
- Consumes: existing `users(id, username, password_hash)`.
- Produces: `UserAccount(UUID id, String username, String passwordHash, String email, OffsetDateTime emailVerifiedAt, String mailLocale)` and `UserRepository.findByEmail(String email)`, `insert(UUID, String, String, String email, String mailLocale)`, `bindEmail(UUID userId, String email, String mailLocale)`, `markEmailVerified(UUID userId, OffsetDateTime verifiedAt)`.

- [ ] **Step 1: Write the failing repository test**

`UserRepositoryEmailTest` needs Postgres. If Testcontainers cannot start, write the test anyway and run the compile plus the unit tests that only construct `UserAccount`. The repository test body:

```java
@Test
void storesLowercaseEmailAndFindsIt() {
    UUID id = UUID.randomUUID();
    userRepository.insert(id, "alice", "hash", "Alice@Example.com", "ru");

    UserAccount stored = userRepository.findByEmail("alice@example.com").orElseThrow();
    assertThat(stored.email()).isEqualTo("alice@example.com");
    assertThat(stored.emailVerifiedAt()).isNull();
    assertThat(stored.mailLocale()).isEqualTo("ru");
}
```

- [ ] **Step 2: Run the test and confirm it fails**

Run: `mvn -pl modules/platform-api -am test "-Dtest=UserRepositoryEmailTest"`

Expected: FAIL because `insert` does not accept email, or the migration columns are missing.

- [ ] **Step 3: Add the migration and repository methods**

`V7__email_verification.sql`:

```sql
ALTER TABLE users
  ADD COLUMN email VARCHAR(320),
  ADD COLUMN email_verified_at TIMESTAMPTZ,
  ADD COLUMN mail_locale VARCHAR(8);

CREATE UNIQUE INDEX users_email_unique ON users (email) WHERE email IS NOT NULL;

CREATE TABLE email_verification_tokens (
  id UUID PRIMARY KEY,
  user_id UUID NOT NULL REFERENCES users(id),
  token_hash CHAR(64) NOT NULL UNIQUE,
  expires_at TIMESTAMPTZ NOT NULL,
  consumed_at TIMESTAMPTZ,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE email_verification_sends (
  id UUID PRIMARY KEY,
  email VARCHAR(320) NOT NULL,
  sent_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX email_verification_sends_email_sent_at
  ON email_verification_sends (email, sent_at DESC);

CREATE TABLE approval_notifications (
  execution_id UUID PRIMARY KEY REFERENCES pipeline_executions(id),
  status VARCHAR(16) NOT NULL,
  attempted_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  sent_at TIMESTAMPTZ
);
```

Normalize email in the repository with `email.trim().toLowerCase(Locale.ROOT)` before every write and lookup. `insert` used by the admin seeder keeps email null:

```java
void insert(UUID id, String username, String passwordHash) {
    insert(id, username, passwordHash, null, null);
}
```

Update every `new UserAccount(...)` in tests to the six-field record. Admin accounts stay `(id, "admin", hash, null, null, null)`.

- [ ] **Step 4: Run the unit tests that construct users**

Run: `mvn -pl modules/platform-api -am test "-Dtest=AuthServiceTest,AdminUserSeederTest"`

Expected: PASS after the record and seeder call sites compile. `UserRepositoryEmailTest` PASS when Docker is available.

- [ ] **Step 5: Commit**

Skip unless the user asks for a commit.

---

### Task 2: Register, verify, and gate login

**Files:**
- Create: `modules/platform-api/src/main/java/com/diploma/platform/platformapi/auth/EmailVerificationService.java`
- Create: `modules/platform-api/src/main/java/com/diploma/platform/platformapi/auth/AuthRejectedException.java`
- Modify: `modules/platform-api/src/main/java/com/diploma/platform/platformapi/auth/AuthService.java`
- Modify: `modules/platform-api/src/test/java/com/diploma/platform/platformapi/auth/AuthServiceTest.java`
- Test: `modules/platform-api/src/test/java/com/diploma/platform/platformapi/auth/EmailVerificationServiceTest.java`

**Interfaces:**
- Consumes: `UserRepository` from Task 1 and `MailTransport.send(String to, String subject, String body)` from Task 4. Until Task 4 exists, declare the interface in this task.
- Produces:
  - `AuthService.register(String username, String email, String password, String locale)` returns `RegisterResult(boolean mailSent)`.
  - `AuthService.login(String username, String password)` returns `LoginDecision` enum `OK`, `INVALID`, `EMAIL_UNVERIFIED`, `EMAIL_REQUIRED`.
  - `AuthService.verify(String rawToken)` returns void or throws `400`.
  - `AuthService.bindEmail(String username, String password, String email, String locale)` returns `RegisterResult`.
  - `AuthService.resendVerification(String email)` returns void.
  - `AuthRejectedException` carries HTTP status and `code`.

- [ ] **Step 1: Write the failing auth tests**

Replace the old two-argument register tests. Add:

```java
@Test
void registerStoresUnverifiedEmailAndDoesNotTreatTheUserAsSignedIn() {
    when(userRepository.findByUsername("alice")).thenReturn(Optional.empty());
    when(userRepository.findByEmail("alice@example.com")).thenReturn(Optional.empty());

    RegisterResult result = authService.register("alice", "Alice@Example.com", "correct-horse", "ru");

    assertThat(result.mailSent()).isTrue();
    verify(userRepository).insert(any(), eq("alice"), any(), eq("alice@example.com"), eq("ru"));
    verify(mailTransport).send(eq("alice@example.com"), any(), contains("/verify?token="));
}

@Test
void loginBeforeVerificationIsRejected() {
    String hash = passwordEncoder.encode("correct-horse");
    when(userRepository.findByUsername("alice")).thenReturn(Optional.of(
            new UserAccount(UUID.randomUUID(), "alice", hash, "alice@example.com", null, "en")));

    assertThat(authService.login("alice", "correct-horse")).isEqualTo(LoginDecision.EMAIL_UNVERIFIED);
}

@Test
void adminLoginDoesNotRequireEmail() {
    String hash = passwordEncoder.encode("correct-horse");
    when(userRepository.findByUsername("admin")).thenReturn(Optional.of(
            new UserAccount(UUID.randomUUID(), "admin", hash, null, null, null)));

    assertThat(authService.login("admin", "correct-horse")).isEqualTo(LoginDecision.OK);
}

@Test
void existingUserWithoutEmailMustBindOne() {
    String hash = passwordEncoder.encode("correct-horse");
    when(userRepository.findByUsername("bob")).thenReturn(Optional.of(
            new UserAccount(UUID.randomUUID(), "bob", hash, null, null, null)));

    assertThat(authService.login("bob", "correct-horse")).isEqualTo(LoginDecision.EMAIL_REQUIRED);
}

@Test
void wrongPasswordStaysInvalidEvenWhenEmailIsUnverified() {
    String hash = passwordEncoder.encode("correct-horse");
    when(userRepository.findByUsername("alice")).thenReturn(Optional.of(
            new UserAccount(UUID.randomUUID(), "alice", hash, "alice@example.com", null, "en")));

    assertThat(authService.login("alice", "nope-nope-nope")).isEqualTo(LoginDecision.INVALID);
}
```

`EmailVerificationServiceTest` covers hash consume:

```java
@Test
void secondUseOfTheSameTokenFails() {
    String raw = service.issue(userId);
    service.consume(raw);
    assertThatThrownBy(() -> service.consume(raw))
            .isInstanceOf(ResponseStatusException.class);
}
```

- [ ] **Step 2: Run the tests and confirm they fail**

Run: `mvn -pl modules/platform-api -am test "-Dtest=AuthServiceTest,EmailVerificationServiceTest"`

Expected: FAIL because `register` still takes two arguments and `login` does not exist.

- [ ] **Step 3: Implement the auth rules**

Email check: `Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")`. Reject blank or non-matching email with `400`. Duplicate email throws `409` with message `Email is already registered`.

Token rules in `EmailVerificationService`:

```java
String issue(UUID userId) {
    jdbc.update("UPDATE email_verification_tokens SET consumed_at = now() WHERE user_id = ? AND consumed_at IS NULL", userId);
    byte[] bytes = new byte[32];
    random.nextBytes(bytes);
    String raw = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    jdbc.update(
            "INSERT INTO email_verification_tokens (id, user_id, token_hash, expires_at) VALUES (?, ?, ?, ?)",
            UUID.randomUUID(), userId, sha256(raw), OffsetDateTime.now().plusHours(24));
    return raw;
}

void consume(String raw) {
    int updated = jdbc.update(
            """
            UPDATE email_verification_tokens
            SET consumed_at = now()
            WHERE token_hash = ? AND consumed_at IS NULL AND expires_at > now()
            """,
            sha256(raw));
    if (updated != 1) {
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Verification link is invalid or expired");
    }
}
```

`sha256` returns lowercase hex of the UTF-8 token.

Login order: blank or wrong password returns `INVALID` before any email check. Then administrator username returns `OK`. Then missing email returns `EMAIL_REQUIRED`. Then null `emailVerifiedAt` returns `EMAIL_UNVERIFIED`. Otherwise `OK`.

Register flow: validate, insert unverified user, issue token, send mail. If `mailTransport.send` throws, catch, log, and return `RegisterResult(false)`. The user row stays.

Bind email: load user, require matching password or throw `401`. If the user already has an email, return `409`. A taken email returns `409`. Then store the email as unverified and send the same verification message. The administrator may bind an email, and administrator login still succeeds when email is empty.

Resend: normalize email. If no unverified user owns it, return without sending. If sends in the last minute are `>= 1` or sends in the last hour are `>= 5`, throw `AuthRejectedException(429, "RESEND_LIMIT", "Wait before requesting another message")`. Otherwise issue a new token and send.

Locale: accept only `ru` or `en`. Any other value is stored as null.

Verification mail body uses `MailMessages.verification(locale, publicUrl + "/verify?token=" + raw)`. Task 4 supplies the real text. Until then a one-line body containing the URL is enough for these tests.

- [ ] **Step 4: Run the auth unit tests**

Run: `mvn -pl modules/platform-api -am test "-Dtest=AuthServiceTest,EmailVerificationServiceTest"`

Expected: PASS.

- [ ] **Step 5: Commit**

Skip unless the user asks for a commit.

---

### Task 3: Expose the auth endpoints

**Files:**
- Modify: `modules/platform-api/src/main/java/com/diploma/platform/platformapi/auth/AuthController.java`
- Modify: `modules/platform-api/src/main/java/com/diploma/platform/platformapi/security/SecurityConfig.java`
- Create: `modules/platform-api/src/main/java/com/diploma/platform/platformapi/auth/AuthExceptionHandler.java`
- Modify: `modules/platform-api/src/test/java/com/diploma/platform/platformapi/auth/AuthIT.java`

**Interfaces:**
- Consumes: Task 2 service methods.
- Produces: `POST /api/auth/register`, `/login`, `/verify`, `/bind-email`, `/resend-verification`. Error JSON is `{ "code": "...", "message": "..." }`.

- [ ] **Step 1: Extend AuthIT with the new contract**

```java
@Test
void registerDoesNotReturnToken() {
    ResponseEntity<Map> response = rest.postForEntity(
            "http://localhost:" + port + "/api/auth/register",
            Map.of("username", "ivy", "email", "ivy@example.com", "password", "correct-horse", "locale", "en"),
            Map.class);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
    assertThat(response.getBody()).doesNotContainKey("accessToken");
}

@Test
void loginBeforeVerificationReturnsEmailUnverified() {
    rest.postForEntity(
            "http://localhost:" + port + "/api/auth/register",
            Map.of("username", "ivy2", "email", "ivy2@example.com", "password", "correct-horse", "locale", "en"),
            Map.class);

    ResponseEntity<Map> response = rest.postForEntity(
            "http://localhost:" + port + "/api/auth/login",
            Map.of("username", "ivy2", "password", "correct-horse"),
            Map.class);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    assertThat(response.getBody()).containsEntry("code", "EMAIL_UNVERIFIED");
    assertThat(response.getBody()).doesNotContainKey("accessToken");
}
```

Set `app.mail.enabled=false` on `AuthIT` so the test does not need Postfix. Keep the existing admin login test: admin still receives a token.

- [ ] **Step 2: Run AuthIT and confirm it fails**

Run: `mvn -pl modules/platform-api -am test "-Dtest=AuthIT"`

Expected: FAIL while register still returns a token. If Docker is unavailable, compile `AuthController` tests that use MockMvc instead:

```java
mockMvc.perform(post("/api/auth/register")
        .contentType(MediaType.APPLICATION_JSON)
        .content("{\"username\":\"ivy\",\"email\":\"ivy@example.com\",\"password\":\"correct-horse\",\"locale\":\"en\"}"))
    .andExpect(status().isCreated())
    .andExpect(jsonPath("$.accessToken").doesNotExist());
```

- [ ] **Step 3: Implement the controller**

```java
@PostMapping("/register")
ResponseEntity<RegisterResponse> register(@RequestBody RegisterRequest request) {
    RegisterResult result = authService.register(request.username(), request.email(), request.password(), request.locale());
    return ResponseEntity.status(HttpStatus.CREATED).body(new RegisterResponse(result.mailSent()));
}

@PostMapping("/login")
LoginResponse login(@RequestBody LoginRequest request) {
    LoginDecision decision = authService.login(request.username(), request.password());
    return switch (decision) {
        case OK -> new LoginResponse(jwtService.issueToken(request.username()));
        case INVALID -> throw new AuthRejectedException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "Invalid credentials");
        case EMAIL_UNVERIFIED -> throw new AuthRejectedException(HttpStatus.FORBIDDEN, "EMAIL_UNVERIFIED", "Confirm the email before signing in");
        case EMAIL_REQUIRED -> throw new AuthRejectedException(HttpStatus.FORBIDDEN, "EMAIL_REQUIRED", "Add an email before signing in");
    };
}
```

`AuthExceptionHandler` writes `code` and `message`. Permit these POST paths in `SecurityConfig`:

```java
.requestMatchers(HttpMethod.POST,
        "/api/auth/login",
        "/api/auth/register",
        "/api/auth/verify",
        "/api/auth/bind-email",
        "/api/auth/resend-verification").permitAll()
```

`POST /api/auth/verify` body is `{ "token": "..." }` and returns `204`.
`POST /api/auth/resend-verification` body is `{ "email": "..." }` and returns `204`.
`POST /api/auth/bind-email` body is `{ "username", "password", "email", "locale" }` and returns `201` with `{ "mailSent": true }`.

- [ ] **Step 4: Re-run the auth HTTP tests**

Run: `mvn -pl modules/platform-api -am test "-Dtest=AuthIT,AuthControllerTest"`

Expected: PASS for the tests that could run. Admin login still returns a JWT.

- [ ] **Step 5: Commit**

Skip unless the user asks for a commit.

---

### Task 4: Send mail through Postfix

**Files:**
- Create: `modules/platform-api/src/main/java/com/diploma/platform/platformapi/mail/MailTransport.java`
- Create: `modules/platform-api/src/main/java/com/diploma/platform/platformapi/mail/SmtpMailTransport.java`
- Create: `modules/platform-api/src/main/java/com/diploma/platform/platformapi/mail/LoggingMailTransport.java`
- Create: `modules/platform-api/src/main/java/com/diploma/platform/platformapi/mail/MailMessages.java`
- Create: `modules/platform-api/src/test/java/com/diploma/platform/platformapi/mail/MailMessagesTest.java`
- Modify: `modules/platform-api/pom.xml`
- Modify: `modules/platform-api/src/main/resources/application.yml`

**Interfaces:**
- Consumes: `app.mail.enabled`, `app.mail.from`, `app.public-url`, `spring.mail.host`, `spring.mail.port`.
- Produces: `MailTransport.send(String to, String subject, String body)` and `MailMessages.verification(String locale, String link)` / `MailMessages.approval(String locale, String connectorName, int versionNumber, String link)`.

- [ ] **Step 1: Write the failing message tests**

```java
@Test
void russianVerificationContainsOnlyRussianAndTheLink() {
    String body = MailMessages.verification("ru", "https://conduit.gaegxh.tech/verify?token=abc");
    assertThat(body).contains("Подтвердите почту");
    assertThat(body).contains("https://conduit.gaegxh.tech/verify?token=abc");
    assertThat(body).doesNotContain("Confirm your email");
}

@Test
void unknownLocaleIncludesBothLanguages() {
    String body = MailMessages.verification(null, "https://conduit.gaegxh.tech/verify?token=abc");
    assertThat(body).contains("Подтвердите почту");
    assertThat(body).contains("Confirm your email");
}

@Test
void approvalMailNamesTheConnectorVersionAndLink() {
    String body = MailMessages.approval("en", "ExchangeRate", 4, "https://conduit.gaegxh.tech/?connector=abc");
    assertThat(body).contains("ExchangeRate");
    assertThat(body).contains("4");
    assertThat(body).contains("https://conduit.gaegxh.tech/?connector=abc");
}
```

- [ ] **Step 2: Run the test and confirm it fails**

Run: `mvn -pl modules/platform-api -am test "-Dtest=MailMessagesTest"`

Expected: FAIL with `MailMessages` missing.

- [ ] **Step 3: Implement mail rendering and transport**

Add to `platform-api/pom.xml`:

```xml
<dependency>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-mail</artifactId>
</dependency>
```

`application.yml`:

```yaml
app:
  public-url: ${APP_PUBLIC_URL:http://localhost:5173}
  mail:
    enabled: ${APP_MAIL_ENABLED:false}
    from: ${APP_MAIL_FROM:Conduit <conduit@gaegxh.tech>}
spring:
  mail:
    host: ${APP_MAIL_HOST:localhost}
    port: ${APP_MAIL_PORT:25}
    properties:
      mail.smtp.auth: false
      mail.smtp.starttls.enable: false
```

`SmtpMailTransport` sends when `app.mail.enabled=true`. `LoggingMailTransport` is the bean when mail is disabled: it logs the recipient and subject and does not log the raw token. Subjects:

- verification `ru`: `Подтвердите почту Conduit`
- verification `en`: `Confirm your Conduit email`
- approval `ru`: `Нужно согласование коннектора`
- approval `en`: `Connector approval required`

Unknown locale concatenates the Russian text, a blank line, and the English text.

- [ ] **Step 4: Run the message tests**

Run: `mvn -pl modules/platform-api -am test "-Dtest=MailMessagesTest,AuthServiceTest"`

Expected: PASS.

- [ ] **Step 5: Commit**

Skip unless the user asks for a commit.

---

### Task 5: Notify the owner when approval is required

**Files:**
- Create: `modules/platform-api/src/main/java/com/diploma/platform/platformapi/pipeline/ApprovalMailService.java`
- Create: `modules/platform-api/src/test/java/com/diploma/platform/platformapi/pipeline/ApprovalMailServiceTest.java`
- Modify: `modules/platform-api/src/main/java/com/diploma/platform/platformapi/pipeline/PipelineService.java`
- Modify: `modules/platform-api/src/test/java/com/diploma/platform/platformapi/pipeline/PipelineServiceTest.java`

**Interfaces:**
- Consumes: `MailTransport`, `app.public-url`, execution id.
- Produces: `ApprovalMailService.notifyIfNeeded(UUID executionId)`.

- [ ] **Step 1: Write the failing notification tests**

```java
@Test
void sendsOneMailToVerifiedOwner() {
    when(notifications.claim(executionId)).thenReturn(true);
    when(recipients.find(executionId)).thenReturn(Optional.of(
            new ApprovalRecipient("owner@example.com", "en", "ExchangeRate", 4, connectorId)));

    service.notifyIfNeeded(executionId);

    verify(mailTransport).send(eq("owner@example.com"), any(), contains("/?connector=" + connectorId));
    verify(notifications).markSent(executionId);
}

@Test
void secondSuccessfulClaimDoesNotSendAgain() {
    when(notifications.claim(executionId)).thenReturn(false);

    service.notifyIfNeeded(executionId);

    verify(mailTransport, never()).send(any(), any(), any());
}

@Test
void missingVerifiedEmailSendsNothing() {
    when(notifications.claim(executionId)).thenReturn(true);
    when(recipients.find(executionId)).thenReturn(Optional.empty());

    service.notifyIfNeeded(executionId);

    verify(mailTransport, never()).send(any(), any(), any());
    verify(notifications).markSkipped(executionId);
}
```

Also add to `PipelineServiceTest.sandboxFinishedOpensApprovalWhenQualityGatesPass`:

```java
verify(approvalMailService).notifyIfNeeded(executionId);
```

- [ ] **Step 2: Run the tests and confirm they fail**

Run: `mvn -pl modules/platform-api -am test "-Dtest=ApprovalMailServiceTest,PipelineServiceTest"`

Expected: FAIL because the service and constructor argument do not exist.

- [ ] **Step 3: Implement claim-then-send**

`claim` inserts `approval_notifications(execution_id, status)` with status `PENDING`. Unique violation returns false when the existing status is `SENT` or `SKIPPED`. If the existing status is `FAILED`, update it back to `PENDING` and return true.

Recipient query:

```sql
SELECT u.email, u.mail_locale, c.name, v.version_number, c.id
FROM pipeline_executions e
JOIN connectors c ON c.id = e.connector_id
JOIN connector_versions v ON v.id = e.version_id
JOIN users u ON u.id = c.created_by
WHERE e.id = ?
  AND u.email IS NOT NULL
  AND u.email_verified_at IS NOT NULL
```

On send success call `markSent`. On exception log and call `markFailed`. Do not throw out of `notifyIfNeeded`.

In `PipelineService.applySandboxFinished`, after `updateExecution(..., WAITING_APPROVAL, ...)`, call `approvalMailService.notifyIfNeeded(executionId)`. Add the new constructor argument and update `PipelineServiceTest.setUp`.

- [ ] **Step 4: Run the pipeline unit tests**

Run: `mvn -pl modules/platform-api -am test "-Dtest=ApprovalMailServiceTest,PipelineServiceTest"`

Expected: PASS.

- [ ] **Step 5: Commit**

Skip unless the user asks for a commit.

---

### Task 6: Registration, verification, and deep-link UI

**Files:**
- Modify: `frontend/src/api/client.ts`
- Modify: `frontend/src/api/client.test.ts`
- Create: `frontend/src/auth/authGate.ts`
- Create: `frontend/src/auth/authGate.test.ts`
- Modify: `frontend/src/pages/RegisterPage.tsx`
- Modify: `frontend/src/pages/LoginPage.tsx`
- Create: `frontend/src/pages/VerifyPage.tsx`
- Modify: `frontend/src/App.tsx`
- Modify: `frontend/src/i18n/messages.ts`

**Interfaces:**
- Consumes: auth endpoints from Task 3.
- Produces: `apiClient.register` returns `{ mailSent: boolean }` and stores no token. `ApiRequestError` exposes `status` and `code`. `authGate(error)` returns `unverified`, `emailRequired`, or `invalid`.

- [ ] **Step 1: Write the failing client and gate tests**

```ts
it('registers with email and does not store a token', async () => {
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue({
    ok: true,
    status: 201,
    text: async () => JSON.stringify({ mailSent: true }),
  }))

  const result = await apiClient.register('ivy', 'ivy@example.com', 'correct-horse', 'ru')

  expect(result.mailSent).toBe(true)
  expect(authTokenStorage.get()).toBeNull()
  expect(fetch).toHaveBeenCalledWith(expect.stringContaining('/api/auth/register'), expect.objectContaining({
    body: JSON.stringify({ username: 'ivy', email: 'ivy@example.com', password: 'correct-horse', locale: 'ru' }),
  }))
})

it('maps an unverified login to the verification gate', () => {
  const error = new ApiRequestError('Confirm the email before signing in', 403, 'EMAIL_UNVERIFIED')
  expect(authGate(error)).toBe('unverified')
})
```

- [ ] **Step 2: Run the frontend tests and confirm they fail**

Run: `npm test` in `frontend`

Expected: FAIL because `register` still takes username and password and `authGate` is missing.

- [ ] **Step 3: Implement the pages**

`request` throws `ApiRequestError` and parses JSON `code` when present.

Register page fields: username, email, password. On success show the check-email message and a resend button. If the response has `mailSent: false`, say the message was not sent and keep the resend button. Do not call `onRegister` with a token. `App` switches to login only when the user chooses sign-in.

Login page: on `unverified`, show the verification message and resend. On `emailRequired`, replace the form with email bind fields and submit `bindEmail`. After bind, show the check-email message.

`VerifyPage` reads `token` from `window.location.search`, calls `apiClient.verify(token)`, and offers sign-in.

`App` boot:

```ts
const path = window.location.pathname
const params = new URLSearchParams(window.location.search)
const pendingConnector = params.get('connector')
if (pendingConnector) {
  sessionStorage.setItem('conduit.pendingConnector', pendingConnector)
}
```

If `path === '/verify'`, render `VerifyPage` even when logged out. After connectors load, if `sessionStorage` has a pending id and the list contains it, select that connector and remove the stored id.

Add English and Russian strings for email, check-email, resend, unverified login, bind email, verify success, and verify failure.

- [ ] **Step 4: Run frontend tests and typecheck**

Run: `npm test` and `npm run build` in `frontend`

Expected: PASS.

- [ ] **Step 5: Commit**

Skip unless the user asks for a commit.

---

### Task 7: Wire compose defaults

**Files:**
- Modify: `docker-compose.yml`
- Modify: `modules/platform-api/src/main/resources/application.yml`
- Modify: `modules/analytics/src/main/resources/application.properties`
- Modify: `services/research/src/main/resources/application.properties`

**Interfaces:**
- Consumes: stand environment values from Task 8.
- Produces: container settings `APP_MAIL_ENABLED`, `APP_MAIL_HOST`, `APP_MAIL_PORT`, `APP_MAIL_FROM`, `APP_PUBLIC_URL`, and CORS origin `https://conduit.gaegxh.tech`.

- [ ] **Step 1: Add the compose environment without changing published ports**

On `platform-api`:

```yaml
APP_MAIL_ENABLED: ${APP_MAIL_ENABLED:-false}
APP_MAIL_HOST: ${APP_MAIL_HOST:-host.docker.internal}
APP_MAIL_PORT: ${APP_MAIL_PORT:-25}
APP_MAIL_FROM: ${APP_MAIL_FROM:-Conduit <conduit@gaegxh.tech>}
APP_PUBLIC_URL: ${APP_PUBLIC_URL:-http://localhost:5173}
extra_hosts:
  - "host.docker.internal:host-gateway"
```

Keep the default CORS value unchanged in compose. The stand `.env` adds `https://conduit.gaegxh.tech` to `APP_CORS_ALLOWED_ORIGINS`.

- [ ] **Step 2: Confirm the frontend nginx config already falls back to `index.html`**

Read `frontend/nginx.conf`. `try_files $uri $uri/ /index.html` already serves `/verify`. Do not change it unless that line is missing.

- [ ] **Step 3: Commit**

Skip unless the user asks for a commit.

---

### Task 8: Stand mail, DNS, HTTPS, and deploy

**Files:**
- Create: `docs/runbooks/conduit-mail-and-https.md`
- Stand only: `/etc/postfix/main.cf`, `/etc/opendkim.conf`, `/etc/dokploy/traefik/dynamic/conduit.yml`, `/opt/conduit/.env`, `/opt/conduit/docker-compose.yml`

**Interfaces:**
- Consumes: Cloudflare token file `/root/dev/cloudflare.env` without printing it.
- Produces: working outbound mail and `https://conduit.gaegxh.tech`.

- [ ] **Step 1: Install outbound Postfix and OpenDKIM**

On the VPS, install `postfix` and `opendkim`. Configure Postfix:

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

Read the conduit subnet with `docker network inspect conduit_default`. Do not open port 25 in the public firewall. If `ufw` is active, confirm `25/tcp` is not allowed from anywhere.

Generate the DKIM key on the server under `/etc/opendkim/keys/gaegxh.tech/conduit.private`. Selector `conduit`. Do not copy the private key into the repo or the chat.

- [ ] **Step 2: Add only the new Cloudflare records**

Using the server token, create:

- `A conduit.gaegxh.tech 185.209.222.190` with `proxied=false`
- apex TXT SPF `v=spf1 ip4:185.209.222.190 -all`
- TXT `conduit._domainkey.gaegxh.tech` with the DKIM public key
- TXT `_dmarc.gaegxh.tech` `v=DMARC1; p=none; rua=mailto:admin@gaegxh.tech`

Do not edit the existing A records. After one real message shows SPF and DKIM pass, replace DMARC with `p=quarantine`.

- [ ] **Step 3: Publish Conduit on Traefik**

Connect the frontend container to `dokploy-network` without recreating Traefik:

```bash
docker network connect dokploy-network conduit-frontend-1
```

Write `/etc/dokploy/traefik/dynamic/conduit.yml` modeled on `panel.yml`, with `Host(\`conduit.gaegxh.tech\`)` and backend `http://conduit-frontend-1:80`. Do not edit other dynamic files.

Add to the frontend compose service, on the stand and in repo `docker-compose.yml` only if the external network exists in that environment. Local compose must still start without `dokploy-network`. Prefer a stand override file `/opt/conduit/docker-compose.stand.yml`:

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

- [ ] **Step 4: Deploy Conduit services**

Set stand `.env` values: `APP_MAIL_ENABLED=true`, `APP_MAIL_HOST=host.docker.internal`, `APP_PUBLIC_URL=https://conduit.gaegxh.tech`, and append the HTTPS origin to `APP_CORS_ALLOWED_ORIGINS`. Do not print `.env`.

Rebuild and recreate `platform-api` and `frontend` only:

```bash
docker compose -p conduit -f docker-compose.yml -f docker-compose.stand.yml up -d --build --no-deps platform-api frontend
```

Then reconnect the new frontend container to `dokploy-network` if compose did not attach it.

- [ ] **Step 5: Check the stand**

- `https://conduit.gaegxh.tech` returns the Conduit UI.
- `http://185.209.222.190:5173` still returns the UI.
- Register a test user to an inbox the operator can open. Confirm the message arrives, the link verifies the account, and login works.
- Existing admin login still works.
- If a connector owned by the verified test user can reach approval without disturbing other runners, confirm one approval message. If that would start or stop a live user pipeline, stop after the registration check and say the approval mail was covered by unit tests only.
- Confirm `panel.gaegxh.tech` and `sobes.gaegxh.tech` still respond.
- Write the runbook with these steps and no secret values.

- [ ] **Step 6: Commit**

Skip unless the user asks for a commit.

---

## Spec coverage

- Registration email, no token, verification link, 24-hour single use: Tasks 2, 3, 6.
- Login gates, admin exemption, bind email, resend limits: Tasks 2, 3, 6.
- Approval mail once, owner only, failure does not roll back status: Task 5.
- Postfix, DKIM, SPF, DMARC, HTTPS host, CORS, port 5173 remains: Tasks 4, 7, 8.
- Bilingual mail text: Task 4.
- Out of scope items are not tasked.
