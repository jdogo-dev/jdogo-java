# Changelog

All notable changes to the Java implementation. The format itself is versioned in [jdogo-spec](https://github.com/jdogo-dev/jdogo-spec); the website and playground in [jdogo](https://github.com/jdogo-dev/jdogo).

## [Unreleased]

## [2.3.0] - 2026-12-03

- **Time columns (spec 2.2), opt-in:** `DocCodec.encode(value, new DocCodec.EncodeOptions(true))` writes columns of canonical UTC timestamps (`2026-11-01T08:05:51Z`, or with exactly three fraction digits) as `+t` / `+t3` differences in seconds or milliseconds; `DocTime` does the exact conversion. Every reader (`DocCodec.decode`, bytes, streams, columnar) gives back the exact strings. Any other value in the column keeps it as text, including one past the 64 rows the writer samples. Readers on spec 2.1 reject these documents, so turn it on once every reader is on 2.2. Off by default: output is unchanged.
- **Implements spec 2.2.0:** the `spec/` pin moves to 2.2.0, and the shared `time_vectors.json` (26 cases) runs in the test suite, as it does in Python and TypeScript.

## [2.2.0] - 2026-12-02

- **`JDogoOptimizer.onReceipt(listener)`** calls the listener with the receipt after every `optimize()`, for logging and metrics; close the returned `AutoCloseable` to remove it. Each listener gets its own copy, and a listener that throws is logged as a warning instead of breaking `optimize()`. See [Logging and monitoring](https://jdogo.dev/docs/monitoring).

- **Spring Boot starter builds against Spring Boot 3.5.16 / Spring Framework 6.2.19** (was 3.4.0 / 6.2.0), closing 15 Dependabot advisories on those versions. Spring stays a `provided` dependency: your application's own Spring Boot 3.x is the one that runs.
- **Release workflow:** the Maven Central job reads the GPG passphrase from `MAVEN_GPG_PASSPHRASE` (setup-java pointed the signing plugin at another variable). The MCP server reports its real version.

## [2.1.0] - 2026-11-29
Implements spec 2.1. Maven coordinates are now `dev.jdogo` (were `com.jdogo`); Java package names are unchanged.
- `JDogoOptimizer`: JDogo is charged its text plus the model's instruction and chosen only when that is cheaper; a format is offered only if it decodes back to the input; receipts with the same fields and reasons as Python and TypeScript.
- `JDogoAI.ask()` returns the expression, the rows it used and an independent check; `JDogoCompute.runCompute(expr, data, true)` and `verifyResult`.
- MCP: protocol negotiation with `structuredContent` and `outputSchema`; `jdogo mcp proxy` rewrites large JSON tool results into JDogo byte-exactly and losslessly; `jdogo_compress` reports tokens against JSON with the instruction.
- Reading: text is read as 1.x only when it carries a 1.x marker; a leading byte-order mark is ignored; whitespace between values is ignored, as in JSON. NaN and Infinity are written as `null`; numbers like `1e999` are rejected.
- `JDogoMapper` and the Spring Boot starter read and write 2.x documents; the starter is a real Boot 3 auto-configuration.
- Context sync (experimental): values keep their types, signatures are required by `verifySignature`, Redis `clear()` no longer flushes the whole database.

## [2.0.0] - 2026-11-19
The 2.x document format.
