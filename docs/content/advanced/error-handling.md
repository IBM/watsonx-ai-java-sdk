---
id: error-handling
title: Error Handling
---

# Error Handling

The SDK provides a typed exception hierarchy so you can catch exactly the errors you care about and let the rest propagate.

---

## Exception hierarchy

API errors are reported through `WatsonxException`, which extends `RuntimeException`. You never need to declare SDK exceptions in `throws` clauses.

```text
RuntimeException
├── WatsonxException              (base: statusCode, message, and the optional error details)
│   ├── AuthenticationTokenExpiredException   ← handled automatically by the SDK
│   ├── AuthorizationRejectedException
│   ├── InvalidInputArgumentException
│   ├── InvalidRequestEntityException
│   ├── JsonTypeErrorException
│   ├── JsonValidationErrorException
│   ├── ModelNotSupportedException
│   ├── ModelNoSupportForFunctionException
│   ├── TokenQuotaReachedException
│   └── UserAuthorizationFailedException
├── EmptyChatResponseException    ← the call succeeded, but there is nothing to read
└── ModerationException           ← the call succeeded, but moderation blocked the output
```

Both chat exceptions live in `com.ibm.watsonx.ai.chat.exception`.

`WatsonxException` exposes:

| Method | Type | Description |
|--------|------|-------------|
| `statusCode()` | int | Status code reported by the HTTP response or a structured SSE error event (e.g. `400`, `429`, `500`) |
| `getMessage()` | String | Original HTTP error body or SSE error payload, or a status message when the HTTP body is empty |
| `details()` | Optional\<WatsonxError\> | Error body returned by the API, empty when there is none. `trace()` is the IBM trace ID (include it when reporting issues) and `errors()` lists each error with `code()` (e.g. `"token_quota_reached"`), `message()` and `moreInfo()` |
| `getCause()` | Throwable | Failure while reading or parsing the error body when it is available to the SDK, otherwise `null` |

If the API returns an error code that does not map to a specific subclass, the base `WatsonxException` is thrown.

A transport failure, such as a connection closing before the response body arrives in full, can surface as an `IOException` before the SDK constructs a `WatsonxException`.

---

## Specific exception types

| Exception | HTTP | Error code | When it occurs |
|-----------|------|------------|---------------|
| `AuthenticationTokenExpiredException` | 401 | `authentication_token_expired` | Token expired mid-request (SDK retries automatically) |
| `AuthorizationRejectedException` | 403 | `authorization_rejected` | API key lacks permission for this operation |
| `InvalidInputArgumentException` | 400 | `invalid_input_argument` | A request parameter has an invalid value |
| `InvalidRequestEntityException` | 400 | `invalid_request_entity` | The request body is malformed or violates constraints |
| `JsonTypeErrorException` | 400 | `json_type_error` | A JSON field has the wrong type |
| `JsonValidationErrorException` | 400 | `json_validation_error` | JSON schema validation failed |
| `ModelNotSupportedException` | 400 | `model_not_supported` | The requested model ID is not available in this region or plan |
| `ModelNoSupportForFunctionException` | 400 | `model_no_support_for_function` | The model does not support the requested capability (e.g. tool calling) |
| `TokenQuotaReachedException` | 429 | `token_quota_reached` | Token quota for the account or project has been reached |
| `UserAuthorizationFailedException` | 403 | `user_authorization_failed` | User-level authorization check failed |

> When the service reports `AuthenticationTokenExpiredException`, the SDK asks the authenticator to invalidate the rejected token before retrying the request. The built-in authenticators discard that token from their caches. Custom authenticators that cache tokens can implement `Authenticator.invalidateToken(String)` to do the same. Configure the retry limit with `WATSONX_RETRY_TOKEN_EXPIRED_MAX_RETRIES`. See [Environment Variables](./environment-variables).

---

## Empty chat responses

`EmptyChatResponseException` is not an API error. The request succeeded, but the response carries nothing that can be turned into an `AssistantMessage`, so the message cannot be built. It is thrown by `ChatResponse.toAssistantMessage()` and `ChatResponse.toAssistantMessages()` when:

- the response contains no choices at all
- a choice carries no message
- a choice has no content, no tool calls and no refusal, for example when the model was truncated by `maxCompletionTokens` before emitting anything

Because it extends `RuntimeException` directly and not `WatsonxException`, a `catch (WatsonxException e)` block will **not** catch it.

`EmptyChatResponseException` exposes:

| Method | Type | Description |
|--------|------|-------------|
| `finishReason()` | FinishReason | Finish reason of the empty choice (e.g. `LENGTH`, `TIME_LIMIT`, `CANCELLED`, `ERROR`), or `INCOMPLETE` when the response has no choices |
| `index()` | int | Zero-based index of the empty choice, or `EmptyChatResponseException.NO_CHOICE` (`-1`) when the response has no choices |
| `response()` | ChatResponse | The original response - useful to inspect token usage or log the raw payload |

`toAssistantMessage()` converts and validates only the choice at index 0, so an empty choice at a later position does not make it throw. `toAssistantMessages()` validates every choice and reports the index of the first empty one. Use it when every alternative must be usable.

---

## Moderation-blocked responses

`ModerationException` is thrown when the moderation system blocked the response entirely, leaving no choices in the output. Like `EmptyChatResponseException`, it is raised by `ChatResponse.toAssistantMessage()` and `toAssistantMessages()` rather than by the request itself, and it extends `RuntimeException` directly, so `catch (WatsonxException e)` will **not** catch it. In streaming mode the returned `CompletableFuture` completes exceptionally with it and `ChatHandler.onError` receives it.

`ModerationException` exposes:

| Method | Type | Description |
|--------|------|-------------|
| `moderations()` | Map\<String, List\<ModerationResult\>\> | Unmodifiable map from detector name (`"pii"`, `"hap"`, `"granite_guardian"`) to the flagged spans, never `null` |
| `getMessage()` | String | Lists the policies that were triggered |

To decide without catching an exception, `TextChatResponse.isBlockedByModeration()` reports the same condition on the response object. See [Content Moderation](/services/chat-service#content-moderation) for the detector configuration.

---

## Usage examples

### Basic error handling

Catch specific subclasses first, then fall back to `WatsonxException` for anything else:

```java
try {
    ChatResponse response = chatService.chat("Hello!");
} catch (TokenQuotaReachedException e) {
    // Quota exceeded - back off and retry later, or switch to a different project
    handleQuotaExceeded();
} catch (ModelNotSupportedException e) {
    // The configured modelId is not available - switch to an alternative
    useAlternativeModel();
} catch (InvalidInputArgumentException e) {
    // A parameter value is wrong - log for debugging
    logger.error("Bad request: {} (trace={})", e.getMessage(), e.details().map(WatsonxError::trace).orElse("n/a"));
} catch (WatsonxException e) {
    // Any other API error
    logger.error("Watsonx error [{}]: {} (trace={})",
        e.statusCode(), e.getMessage(), e.details().map(WatsonxError::trace).orElse("n/a"));
}
```

### Handling an empty chat response

`EmptyChatResponseException` is raised when the assistant message is built, not when the request is sent, so catch it around the conversion:

```java
ChatResponse response = chatService.chat("Hello!");

try {
    AssistantMessage message = response.toAssistantMessage();
    System.out.println(message.content());
} catch (EmptyChatResponseException e) {
    switch (e.finishReason()) {
        // Truncated before producing output - raise maxCompletionTokens and retry
        case LENGTH -> retryWithLargerBudget();
        // The request hit the server time limit or was cancelled
        case TIME_LIMIT, CANCELLED -> retryLater();
        default -> logger.warn("Empty choice {} ({}): {}",
            e.index(), e.finishReason(), e.getMessage());
    }
}
```

### Handling an HTTP timeout

When the HTTP timeout set with `timeout(Duration)` expires, the failure is not a `WatsonxException`. The cause chain contains a `java.net.http.HttpTimeoutException`, so a handler that catches only `WatsonxException` does not intercept it. `timeLimit` is a different limit, enforced by the service, and it ends a generation with `FinishReason.TIME_LIMIT`.

### Handling transient errors

The SDK automatically retries `429`, `502`, `503`, `504`, and `520` responses with exponential backoff starting at 300 ms and capped at 8 seconds. `GET` and `HEAD` requests also retry `500`, `521` and `524`, up to three times (see [Environment Variables](./environment-variables)). If retries are exhausted, `WatsonxException` is thrown with the final status code. To implement your own retry on top:

```java
int attempts = 0;
while (attempts < 3) {
    try {
        return chatService.chat("Hello!");
    } catch (WatsonxException e) {
        if (e.statusCode() == 503 && attempts < 2) {
            attempts++;
            Thread.sleep(1000L * attempts);
        } else {
            throw e;
        }
    }
}
```
