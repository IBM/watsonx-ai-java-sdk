---
id: environment-variables
title: Environment Variables
---

# Environment Variables

The SDK can be tuned at runtime via environment variables, without requiring code changes or recompilation. Variables are read once at startup and cached for the lifetime of the JVM.

---

## Retry configuration

The SDK automatically retries failed requests in two distinct scenarios: **expired authentication tokens** and **transient HTTP errors**. Both behaviors are configurable independently.

| Variable | Type | Default | Description |
|----------|------|---------|-------------|
| `WATSONX_RETRY_TOKEN_EXPIRED_MAX_RETRIES` | `Integer` | `1` | Maximum retry attempts when a request fails due to an expired authentication token. The built-in authenticators discard the rejected token before the retry. |
| `WATSONX_RETRY_STATUS_CODES_MAX_RETRIES` | `Integer` | `10` | Maximum retry attempts for transient HTTP errors. Applies to status codes `429`, `502`, `503`, `504`, and `520`. |
| `WATSONX_RETRY_STATUS_CODES_BACKOFF_ENABLED` | `Boolean` | `true` | When `true`, retries use exponential backoff - the interval doubles after each failed attempt. Set to `false` for fixed-interval retries. |
| `WATSONX_RETRY_STATUS_CODES_INITIAL_INTERVAL_MS` | `Long` | `20` | Initial retry interval in milliseconds. When exponential backoff is enabled, this is the base interval that doubles with each retry. |

---

## HTTP response body

| Variable | Type | Default | Description |
|----------|------|---------|-------------|
| `WATSONX_HTTP_READ_TIMEOUT_MS` | `Long` | `1800000` | Maximum idle time in milliseconds while the HTTP response body subscriber waits for data, including during streaming. Set to `0` to disable. |

---

## I/O Executor

| Variable | Type | Default | Description |
|----------|------|---------|-------------|
| `WATSONX_IO_EXECUTOR_THREADS` | `Integer` | _unset_ | Caps the I/O executor to a fixed-size pool of this many threads. When unset, the default executor is used: virtual threads on Java 21+, a cached thread pool on Java 17 to 20. Has no effect if a custom [`IOExecutorProvider`](./spi#executor-spi) is registered. |

> `ChatHandler` calls use the callback executor. `TextGenerationHandler` calls are part of stream processing on the HTTP client's I/O executor. See [Executor SPI](./spi#executor-spi) for details.
