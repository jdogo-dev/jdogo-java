# Changelog

All notable changes to the Java implementation. The format itself is versioned in [jdogo-spec](https://github.com/jdogo-dev/jdogo-spec); the website and playground in [jdogo](https://github.com/jdogo-dev/jdogo).

## Unreleased

- **`jdogo-cli` jar: third-party notices kept.** The jar bundles Jackson, SLF4J and JTokkit. It now carries `META-INF/THIRD-PARTY-NOTICES.txt` (with JTokkit's MIT licence, which its own jar does not include), and the NOTICE files of the Jackson modules are appended in full instead of one overwriting the others (Apache License 2.0 section 4(d)).
- **`JDogoAI.ground()` (count grounding in `formatQueryPrompt` and `ask()`) no longer slows down on long questions.** The pattern that strips a trailing "respond with only ..." backtracked on long runs of whitespace (Python: 12 s on 20,000 spaces). The new pattern gives the same result on every input; the same change is in the TypeScript SDK, where 300,000 random questions were compared and none differ.

## [3.1.1] - 2026-12-25

All 11 JDogo SDKs are released together as 3.1.1, on jdogo-spec `471a217`. The only code change is in jdogo-js (TypeScript / JavaScript).

- No changes in this SDK; it is released so every SDK keeps one version.

## [3.1.0] - 2026-12-24

All 11 JDogo SDKs are released together as 3.1.0, on jdogo-spec `471a217` (218 shared compute cases).

Fixes in `JDogoCompute` (jdogo-ai, also used by jdogo-mcp): a wrong total can no longer pass the independent check. The same rules as jdogo-js 3.0.3, checked by the new exact-sum cases in `spec/fixtures/compute_vectors.json`.

- **Exact sums.** `sum` added `double`s, so eleven times `999999999999999` gave `1.0999999999999988E16`, and `verifyResult` added the same way and said `passed`. Each value is now added as the decimal it is written as (`BigDecimal`), so whole totals past 2^53 and `long` values past 2^53 stay exact, and `0.1 + 0.2` is `0.3`. A total a `double` holds exactly is still a `Double`; any other total is its decimal digits in a `String` (`"10999999999999989"`).
- **The check is exact for whole numbers.** `verifyResult` recounts a sum of whole numbers with `BigInteger`, so a rounded total is a `mismatch`; an exact total given as digits passes.
- **Out-of-range values fail.** `Infinity` and `NaN` in an aggregate return an error ("Value out of range"). The check reports them as `not checked: value out of range`.
- `avg` divides the exact total, and `median` takes its midpoint without overflowing.
- **Group-by ranks exact totals.** `top`/`bottom`/`rank` group by `sum` or `avg` scored each group by adding `double`s, so `1e14 + 0.001 - 1e14` (A) lost to `0.0005` (B); each score is now the exact total (or exact average), rounded once, and ties compare exactly. `verifyResult` recounts decimal sums and averages from the values as written, so a total of `0.001` after cancellation is `passed` and `0` is a `mismatch`.
- **Spring Boot starter builds against Spring Boot 4.2 / Spring 7.1** (was 3.5.16 / 6.2.19, which have open advisories and no fixed 3.5 or 6.2 release). Spring stays `provided`, so apps keep their own version; CI also tests the starter on Boot 3.5 / Spring 6.2, and Boot 3.5 apps work as before.

Time columns (spec 2.2, `+t` / `+t3`): faster reading, and the option in the CLI and Spring Boot. Every document is written with the same bytes as before, and every value reads back the same.

- **Reading time columns is about twice as fast** (10,000 rows: about 6–11 ms down to 3–4 ms on a loaded 8-core machine, measured interleaved in one JVM). Each cell built its timestamp text with a `StringBuilder` and `Long.toString` for every part; a column now fills one `char[]` and keeps the `YYYY-MM-DDT` part while the day stays the same. Writing parses each timestamp without allocating (`DocTime.value`).
- The memoized-schema shortcut that time columns used to skip is no longer used by any call (it was taken out in spec 2.3 because it made the output depend on earlier calls), so writing with `timeDeltas` costs no more than writing without it.
- **`jdogo compact --time-deltas`** writes UTC timestamp columns as `+t` / `+t3` differences; it is refused with `-t` or `-r`.
- **`jdogo.time-deltas=true`** (Spring Boot) makes `JDogoHttpMessageConverter` write compact responses with time columns (`setTimeDeltas(true)` by hand). Typed responses are written without them. Default off: readers before JDogo 2.3 reject time columns.
- New benchmark `jdogo-core/src/test/java/com/jdogo/bench/TimeColumnsBench.java` (not run by `mvn test`).

The MCP server's `jdogo_compute` tool (jdogo-mcp) never calls an incomplete or wrong answer verified: the same rules as `jdogo_ctx` query in `@jdogo/mcp-proxy` 4.2.0.

- **`complete` and `verified` on every result.** A successful result now carries `matched_rows`, `total_rows`, `complete: true|false` and `verified`, the independent check (`passed`, `mismatch: ...`, `not checked: ...`). Before, it returned only `ok` and `value`, unchecked.
- **Values that are not numbers are left out and reported.** `sum`, `avg`, `min`, `max` and `median` over a column with values such as `"N/A"` used to fail with "Non-numeric value"; they now answer over the numbers, say how many values were left out (`skipped_non_numeric`, counting only rows the `where` filter matches), and report `complete: false` with `verified: "incomplete: 1 value is not a number and was left out"` instead of `passed`.
- **Long whole numbers written as text are added exactly.** A `sum` over a column that holds a whole number as text with more than 15 digits (`"9007199254740993"`) adds it exactly (`added_exactly_from_text`) instead of leaving it out; other aggregates leave it out and say so. A code such as `"00042"` is never added.
- **Out-of-range numbers stay text.** `1e400` (which read as Infinity) and `1e-400` (which read as 0) are kept as written, so they cannot turn into a wrong total; an aggregate leaves them out and reports the answer as incomplete. Whole numbers read exactly (`long`, or `BigInteger` past 64 bits).
- **Exact sum totals as digits.** A sum past 2^53 is written as its digits (`"9007199254740994"`), not `9.007199254740994E15`. The tool's `outputSchema` lists the new fields.

## [3.0.2] - 2026-12-08

Spec 2.3.2. No output changes: every document is written with the same bytes as 3.0.1.

- **Redis over TLS:** `SocketRedisAdapter.tls(host, port, timeoutMs, password)` and a constructor that takes an `SSLSocketFactory` connect with TLS, check the server certificate and that it was issued for `host`; `isAvailable` has a TLS overload. The plain constructors are unchanged: they send commands, snapshots and the password unencrypted, so use them only on a trusted network.
- **MCP proxy, spec 2.4 rules 3.7 to 3.12 and 5.1** (the same rules and 74 recorded sessions, byte for byte, as `@jdogo/mcp-proxy`): reads a block that is the `str()` of Python values (3.7, the SQLite server) and keeps up to three lines of text before JSON (3.8, the fetch server); rewrites the copy of a block in `structuredContent` with it (3.9); turns a part of a JSON array (a `head` or a page) into a table that says it is a part (3.10); `--end-mark` (3.11) and `--max-result-chars` (3.12), both off by default; and a session note in the `initialize` response (5.1, `--no-session-note`). **`minChars` now defaults to 2,000** (was 400): smaller results cost about as much either way. On five official MCP servers the proxy saves 33.2% of all tool output instead of 15.7%.
- **Readable instruction wording** (the same text in Python, TypeScript and Java): the sentence that tells a model how to read a readable or `auto` table names nested columns by their full path (`customer.name`), explains list notes outer list first, and says the table holds every row. The encoded data does not change; prompts that include the instruction do.
- The POMs list the JDogo Project as developer.
- Tests run the shared vectors of spec commit `89e5317` (6 new API cases).

## [3.0.1] - 2026-12-06

Spec 2.3.2. No output changes: every document is written with the same bytes as 3.0.0.

- **Security: expansion limit (spec 2.3.2 section 8).** Column constants, dictionary entries, prefixes, suffixes and `^` cells let a short document stand for far more data: 0.3 MB could read as 10 GB once written out. `DocCodec` now counts what these copy and throws past 50,000,000 characters; `JDogo.decode` reports it as `SecurityLimitExceededException`. `JDogoConfig.builder().maxExpansion(n)`, `DocCodec.decode(text, depth, collection, expansion)`. Stream readers count per row.
- **`JDogo.decode(text, DecodeOptions)`**: depth, collection and expansion limits on the stable call (`DecodeOptions.DEFAULT.withMaxCollection(1_000_000)`), so tables of more than 100,000 rows can be read without building a mapper.
- **Typed limit errors:** the reader's limits throw the new `DocLimitException` (an `IllegalArgumentException`, as before). `JDogo.decode`, the mappers and `com.jdogo.stream` recognise limits by that type instead of matching the message text ("Maximum", "exceeds"); the payload limit keeps its `JDogoDeserializationException` with a `DocLimitException` cause.
- **Stream readers read any number of rows by default** (`new StreamReader(reader)`, `new JDogoStreamReader(reader)`); before, they stopped at 100,000. Lists inside a row are still held to 100,000 items, and the constructors that take limits still bound the rows as before. New constructors take the per-row expansion limit.

## [3.0.0] - 2026-12-05

The stable API: the same five calls as every JDogo SDK, and a stability mark on everything else. The format does not change: spec 2.3.1, the same bytes as 2.4.

- **Receipt reason for a format that throws is `encode error`**, without the exception's class name, so the text is the same in every SDK (Python and TypeScript now have `rejected` and the token budget too).
- **Data classes and immutable classes decode:** `JDogo.decode(text, Type.class)` (and the mapper) bind a class without a no-argument constructor through its constructor. Plain Kotlin data classes work without `@JvmRecord`, and missing keys take their Kotlin default values. Parameter names come from `-parameters` class files, or for Kotlin from the constructor-ordered backing fields, with no kotlin-reflect. Other classes give a clear error instead of "No accessible constructor".
- **`JDogoAI.AskFlow` (`@Beta`):** `ask` as steps (`prompt()`, `reply(...)`, `result()`) for callers that reach the model asynchronously. `JDogoAI.ask` is a loop over it, with the same results.
- **Kotlin:** `decodeJDogo<T>()` is reified (`decodeJDogo<User>()`, `decodeJDogo<List<User>>()`, `decodeJDogo<Any?>()` for the tree; also on `ByteArray`), replacing the untyped `decodeJDogo()`. `ask` is now `suspend`, so the lambda can call an async client, without a coroutines library; `askBlocking` is the blocking form.
- **`JDogo` matches the other SDKs on the shared API vectors** (spec `fixtures/api_vectors.json`, 56 cases): `encode(null)` writes `~` (was `null`), a bare `@` decodes to an empty list (the 1.x empty list, spec 2.1 rule 10.3; was null), and text nested too deep throws `SecurityLimitExceededException` (the mapper wrapped it in `JDogoDeserializationException`).
- **`JDogoAI` stable set pinned:** only `optimize`, `onReceipt` and `ask` (with `AskResult`, `AskOptions`, `LLMCaller`) are stable; the prompt helpers, instructions, grounding and compute delegates are now marked `@Beta`. `JDogoAIStableSurfaceTest` fails if anything else becomes stable by accident.
- **`com.jdogo.stream` (stable):** `StreamReader`, `StreamWriter`, `ColumnarBatch` and a visitor through `Streams`, the same module the other SDKs have. They wrap the readers and writers in `core.doc`, which is now internal as a whole. Errors are `JDogoException`s, as in `JDogo.decode`.
- **`@Beta`, `@Experimental` and `@Internal` are kept at runtime** (`RetentionPolicy.RUNTIME`), so tests and tools can read them.
- **The MCP server reports the build's version** (`serverInfo.version`), not a hard-coded `2.4.1`; the CLI jar's manifest carries `Implementation-Version`.
- **Release hardening:** the publishing job runs in the `release` environment. Add required reviewers and move any publishing secrets there (see the hub's RELEASING.md), so a tag cannot publish without an approval.
- **Round trips (spec 2.3.1, section 7):** four values that were written but did not read back now do. Record lines (`@:`) read a list or object followed by another field (`a=[1] b=2` failed with "expected ' '"), and write a fraction with its leading zero (`b=-0.25`; `-.25` read back as text). A top-level string that starts with U+FEFF or `!JDOGO/` is now quoted (the BOM was dropped; `"!JDOGO/2 @mode TYPED"` read back as null). `RoundTripVectorsTest` runs the spec's `round_trip_vectors.json`.
- **Mapper:** reads text as the older typed format only when it starts with `!JDOGO/2 @mode TYPED`. It used to switch whenever `@mode TYPED` appeared in the first 256 characters, so a cell or a quoted string containing it broke the document.
- **Windows line endings:** a document with `\r\n` between lines now reads as with `\n`, as spec 2.0 requires and the other SDKs do. Before, a row ending in `\r\n` was an error ("expected '\n'"), and with `\r\n` after the header the last column's name kept the `\r`.
- **MCP proxy keeps every byte it does not rewrite.** A rewrite used to re-serialise the whole response, so other values changed spelling (`1e3` became `1E+3`, `1.50` became `1.5`, `-0` became `0`, `\/` became `/`). Now only the rewritten `text` values are replaced and `_meta.jdogo` is added; the rest of the response stays as the server sent it. Decisions and savings are unchanged (`measure_mcp_proxy.py`: the same report before and after).
- **MCP proxy rewrites only values every reader holds exactly:** a decimal a double gives back exactly is used as that double (so `1e3` is written `1000`, as in the other SDKs, not `1E+3`); a decimal no double holds, or an object key JavaScript would reorder (`"1001"`), keeps its block untouched. `DocEscaper.jsNumber` is public.
- **Shared proxy vectors:** `McpProxyVectorsTest` replays the 37 sessions of spec 2.4's `mcp_proxy_vectors.json` byte for byte, including payload text that tries to add instructions. The `spec/` pin moves to the spec 2.4 draft.
- **`com.jdogo.JDogo` (jdogo-core):** `encode(value)`, `encode(value, EncodeOptions)` with `Mode.COMPACT`, `READABLE` or `TYPED` and `timeDeltas`, `decode(text)` and `decode(byte[])`, `decode(text, Type.class)` and `decodeList(text, Type.class)` for your own records and beans, `MAX_DEPTH`, `version()`. `decode` reads compact, readable and typed text, any JSON and 1.x text. Errors are `JDogoException`s: `JDogoDeserializationException` for invalid text, `SecurityLimitExceededException` for limits.
- **Fix:** encoding a tree nested deeper than 64 levels wrote text that no decoder reads; `JDogo.encode` refuses it, as Python and TypeScript do.
- **`JDogoAI.optimize` returns `OptimizeResult(text, Receipt)`**, built on the same engine and receipt as the other SDKs (the shared receipt vectors). `Receipt` is a record (`chosen`, `reason`, `tokenizer`, `candidates`, `instructionTokens`, `savedTokens`, `savedPercent`, `fallback`, `encodeMs`, `rejected`, `budgetTokens`, `overBudget`) with `toMap()` / `fromMap()`. Options: `OptimizeOptions` (formats, tokenizer, token budget).
- **`JDogoAI.onReceipt(Consumer<Receipt>)`** gives typed receipts.
- **`JDogoAI.ask(question, rows, llm, AskOptions)`** replaces the overloads with boolean flags.
- **The detailed comparison moves to `JDogoAI.analyze`** (`@Beta`): what `JDogoAI.optimize` returned in 2.x (`OptimizationResult`, every candidate's metrics, `formatPrompt`).
- **Stability marks:** `@Beta`, `@Experimental` and `@Internal` in `com.jdogo.api`. Internal: the codec packages (`core.codec`, `core.format`, `core.lexer`, `core.mapper`, `core.reflect`, `format.*`) and `core.doc` apart from its streaming classes. Beta: `ai.compute`, `ai.optimizer`, `ai.tokenizer`, the `Optimization*` classes, `CostEstimator`, `AccuracyRiskEstimator`. Experimental: the context modules.
- **Kotlin:** `toJDogo(mode, timeDeltas)`, `decodeJDogo()`, and, with `jdogo-ai` (now an optional dependency of `jdogo-kotlin`), `optimize(...)` with named arguments and destructuring, `ask(question, rows) { prompt -> ... }` and `onReceipt { }`.
- **1.x:** Java writes 1.x text only for reference tracking (shared and cyclic objects through the mapper), which stays; reading 1.x text stays, as spec 2.1 rule 10.3 requires.

### Upgrading from 2.x

| 2.x | 3.0 |
|---|---|
| `DocCodec.encode(v)` | `JDogo.encode(v)` (`DocCodec` is `@Internal`) |
| `DocCodec.decode(s)`, `mapper.decode(s, Object.class)` | `JDogo.decode(s)` |
| `DocCodec.decodeRecords(s, Order.class)`, `DocBinder.fromTree(tree, Order.class)` | `JDogo.decodeList(s, Order.class)`, `JDogo.decode(s, Order.class)` |
| `DocCodec.encodeRecords(orders)` | `JDogo.encode(orders)` |
| `DocCodec.encodeLegibleKeys(v)` | `JDogo.encode(v, EncodeOptions.of(Mode.READABLE))` |
| `DocCodec.encode(v, new DocCodec.EncodeOptions(true))` | `JDogo.encode(v, new EncodeOptions(Mode.COMPACT, true))` |
| `JDogoOptimizer.create().optimize(v)` → `OptimizedPayload` with a `Map` receipt | `JDogoAI.optimize(v)` → `OptimizeResult` with a `Receipt` (`JDogoOptimizer` stays as the `@Beta` engine) |
| `JDogoOptimizer.onReceipt(Consumer<Map<String,Object>>)` | `JDogoAI.onReceipt(Consumer<Receipt>)` |
| `JDogoAI.optimize(v[, OptimizationOptions])` → `OptimizationResult` | `JDogoAI.analyze(v[, OptimizationOptions])` (`@Beta`) |
| `JDogoAI.ask(q, rows, llm, fallback)`, `ask(q, rows, llm, fallback, groupBy)` | `JDogoAI.ask(q, rows, llm, new AskOptions(fallback, groupBy))` |

## [2.4.1] - 2026-12-04

- **MCP proxy no longer drops text after a JSON value.** A tool result whose text block was a JSON value followed by more text, such as `[...] (showing 24 of 500 users)`, was rewritten from the JSON alone, and the rest was lost (2.1.0 to 2.4.0). Such blocks now pass through unchanged. If you run `jdogo-cli mcp proxy`, upgrade.

## [2.4.0] - 2026-12-03

Implements spec 2.3.0. Every change below comes from the December 2026 model benchmark: 5 current models answered 1,009 questions each, and a held-out set checked the results on data no prompt was tuned on.

- **Identical bytes in every SDK:** the compact writer now gives the same bytes as the other two SDKs on every shared vector: number spelling, `\b` and `\f` escapes, column forms chosen from all rows, the collapse guard, the ditto rule for whole floats, and a UTF-16 token estimate. The hub fuzzers byte-compare tables and re-encode decoded values.
- **Prompt layout:** ISO timestamps stay whole, so a model can compare them with the times a question names. Columns missing from 20% or more of the rows are written as named fields (`@:` hybrid rows). Prefix notes describe the column instead of asking the model to add text. Rows of tables of 20 or more are numbered by default; it helps small models count (Qwen3.8 Flash +5.6 points) and costs 5–10% more tokens. Turn it off with `OptimizationOptions.builder().numberRows(false)`.
- **`ask()` (compute):** `is missing` and `is present` tell a missing field from a null one; min and max work on text and timestamps; a nested field can be named by its leaf (`city` for `customer.city`); the schema card counts nulls and missing fields apart; answer-format sentences such as "Respond with only the number" are removed before the model writes its expression. Counting with `ask()`: 250 of 250, against 223 when the model counts the rows.
- **Context for models:** `ContextModelView.format(items)` and `ContextModelView.INSTRUCTION` give a model the snapshot and its deltas without hashes and with operations as words. Same accuracy as JSON + JSON Patch (180 of 180) with 17% fewer tokens.
- **Shared vectors:** compute, legible, grounding (numbered rows), context (`modelView`) and instruction vectors from spec 2.3.0; the `spec/` pin moves to 2.3.0.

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
