# Connector chat question mail

**Date:** 2026-12-21  
**Status:** approved  
**Scope:** email the connector owner when the parameter chat opens a new question

## Goal

When the connector chat asks for a required parameter, the owner receives one email with the question and a link to that connector. Research questions are outside this change.

## Decisions

- The mail is sent only for a newly opened parameter-chat question.
- The recipient is the connector owner, and only when that owner has a verified email.
- The administrator receives the mail only if that account has a verified email.
- One successful send belongs to one opened question. Opening the connector page again does not send the same question again.
- The next question, opened after an answer, gets its own email.
- Message language follows the owner's saved `mail_locale`. An empty locale sends both Russian and English.
- The link is `{publicUrl}/?connector={connectorId}`. On the stand, `publicUrl` is `https://conduit.gaegxh.tech`.
- A missing verified email or an SMTP failure leaves the chat question open. The failure is logged.
- A failed send is retried. A successful send is not repeated.
- Secrets are not included in the message.

## Flow

`ConnectorChatService` opens a question only when a required parameter is still unresolved and no matching open question already exists.

After that insert, `platform-api` claims a notification row for the chat message id and sends the mail. The claim prevents a second successful send for the same question.

The message contains:

- connector name
- the question text
- the connector link

A scheduled retry sends notifications that are still failed and whose question is still open. A question that was already answered is not mailed again.

## Storage

Migration `V10` adds `connector_chat_notifications`:

- `message_id` — the chat question message, unique
- `status` — `pending`, `sent`, `failed`, or `skipped`
- `attempted_at`
- `sent_at`

## Errors

| Case | Result |
| --- | --- |
| Owner has no verified email | Question stays open, no email, reason logged |
| SMTP failure | Question stays open, failure logged, later retry |
| Same open question loaded again | No second successful email |
| Question already answered before retry | Retry skipped |

## Testing

- Opening a new chat question records one notification and sends one message to a verified owner.
- Loading the same open question again does not send a second message.
- Answering and opening the next question sends one new message.
- An owner without a verified email gets no message, and the question stays open.
- An SMTP failure leaves the question open and a later retry sends once.

## Out of scope

- Mail for research questions.
- Mail when a required parameter is filled from context and no question is asked.
- Copying the message to the administrator.
- Changing the chat UI.
