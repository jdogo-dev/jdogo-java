# JDogo for Java

[![CI](https://github.com/jdogo-dev/jdogo-java/actions/workflows/ci.yml/badge.svg)](https://github.com/jdogo-dev/jdogo-java/actions/workflows/ci.yml)
[![Maven Central](https://img.shields.io/maven-central/v/dev.jdogo/jdogo-core.svg)](https://central.sonatype.com/namespace/dev.jdogo)
[![Spec](https://img.shields.io/badge/spec-2.1-blue.svg)](https://github.com/jdogo-dev/jdogo-spec)
[![License](https://img.shields.io/badge/license-Apache--2.0-green.svg)](LICENSE)

**JDogo** is a compact, lossless text format for structured data. Sent to a language model, it costs about half the tokens of JSON (−53% on 60 production payloads, measured with o200k), and every value comes back exactly. This is the Java implementation, the reference for the format: Java 17+.

Website, docs and playground: **[jdogo.dev](https://jdogo.dev)**

## Install

```xml
<dependency>
  <groupId>dev.jdogo</groupId>
  <artifactId>jdogo-core</artifactId>
  <version>2.1.0</version>
</dependency>
```

## Use

```java
import com.jdogo.core.doc.DocCodec;

String text = DocCodec.encode(orders);   // JDogo text
Object back = DocCodec.decode(text);     // exactly the same value back
```

```text
@id+,customer,status,total
1001,Customer 0,shipped,20
1,Customer 1,pending,25
...
```

Any JSON is also valid JDogo, so readers accept both.

### Exact answers with `ask()`

```java
import com.jdogo.ai.JDogoAI;

JDogoAI.AskResult res = JDogoAI.ask("How many orders are pending?", orders, prompt -> callModel(prompt));
res.answer();      // 3
res.expression();  // count where status = "pending"
res.rowRefs();     // [1002, 1004, 1006]
res.check();       // "passed": a second, independent evaluator agrees
```

### Send the cheaper format

```java
OptimizedPayload p = JDogoOptimizer.create().optimize(rows);
p.content();   // JDogo, or JSON when the model's instruction would cost more than JDogo saves
p.receipt();   // chosen format, reason, measured o200k tokens, tokens saved after the instruction
```

## Modules

| Artifact | What |
|---|---|
| `jdogo-core` | The codec (`DocCodec`), streaming reader and writer, columnar reader, object binding |
| `jdogo-optimizer` | `JDogoAI` (prompts, `ask()`, compute), `JDogoOptimizer`, cost estimates |
| `jdogo-tokenizer` | o200k and cl100k token counts |
| `jdogo-compact`, `jdogo-typed`, `jdogo-json`, `jdogo-toon-adapter`, `jdogo-arrow` | Formats and bridges for the `JDogoMapper` API |
| `jdogo-spring-boot-starter` | `application/jdogo` content negotiation for Spring MVC |
| `jdogo-spring-ai` | Spring AI prompt and tool-result helpers |
| `jdogo-jackson`, `jdogo-kotlin` | Jackson tree codec, Kotlin extensions |
| `jdogo-mcp` | MCP server (`jdogo mcp start`) and the MCP proxy (`jdogo mcp proxy`) |
| `jdogo-context-core`, `jdogo-context-store*` | Context sync (experimental): snapshots, deltas, signed envelopes; memory, SQLite and Redis stores |
| `jdogo-schema`, `jdogo-schema-jdbc` | Schema registry with compatibility checks |
| `jdogo-cli` | The `jdogo` command: `compact`, `decode`, `tokens`, `cost`, `diff`, `gbnf`, `mcp` |
| `jdogo-legacy` | Reads JDogo 1.x text |

## Compatibility

This library implements **JDogo spec 2.1** ([jdogo-spec](https://github.com/jdogo-dev/jdogo-spec), pinned as the `spec/` submodule) and is the reference the fixtures are generated from. It writes the same bytes as the [Python](https://github.com/jdogo-dev/jdogo-python) and [TypeScript](https://github.com/jdogo-dev/jdogo-js) implementations; the [jdogo](https://github.com/jdogo-dev/jdogo) repository fuzzes all three together.

## Development

```bash
git clone --recurse-submodules https://github.com/jdogo-dev/jdogo-java
cd jdogo-java
mvn -q verify
```

Contributions are welcome: see [CONTRIBUTING](https://github.com/jdogo-dev/.github/blob/main/CONTRIBUTING.md). Report security issues privately: see [SECURITY](https://github.com/jdogo-dev/.github/blob/main/SECURITY.md).

## License

[Apache-2.0](LICENSE)
