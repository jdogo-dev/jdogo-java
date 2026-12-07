<p align="center"><a href="https://jdogo.dev"><img src="https://jdogo.dev/assets/readme/hero.svg" alt="The same five records cost 121 tokens as JSON, 83 as TOON and 67 as JDogo" width="100%"></a></p>

# JDogo for Java

[![Maven Central](https://img.shields.io/maven-central/v/dev.jdogo/jdogo-core.svg?label=Maven%20Central)](https://central.sonatype.com/namespace/dev.jdogo)
[![Java](https://img.shields.io/badge/Java-17%2B-blue.svg)](https://jdogo.dev/docs/java)
[![License](https://img.shields.io/badge/license-Apache--2.0-green.svg)](https://www.apache.org/licenses/LICENSE-2.0)
[![Docs](https://img.shields.io/badge/docs-jdogo.dev-orange.svg)](https://jdogo.dev/docs/)

JDogo is a compact, lossless text format for structured data, built for language models. It writes your rows as a table, each key once, so a model reads about **half the tokens of JSON**, and `decode()` gives you back **exactly** the value you sent: same types, same numbers, same keys.

```java
String text = JDogo.encode(rows);   // send this to the model
Object back = JDogo.decode(text);   // every value back, exactly
```

This is the reference implementation of the format, for Java 17 and newer, with Spring Boot, Jackson, Kotlin and MCP integrations. **[Try it on your own data in the playground →](https://jdogo.dev/playground)**

## Why JDogo

| | Measured |
|---|---|
| **Fewer tokens** | −53% prompt tokens against JSON, −30% against TOON 4.4, on 60 production payloads (o200k) |
| **Smaller on the wire** | 66% fewer bytes than minified JSON on 200 test payloads, 31% fewer after gzip and 21% smaller than Avro after gzip, with no schema to share |
| **Lossless** | 200 of 200 round trips exact, including 50-digit decimals and 200-bit integers |
| **Same accuracy, lower cost** | Five current models answered 74 table questions about as well from JDogo as from JSON (364 vs 369 of 370, not a significant difference), with 40% fewer input tokens |
| **Exact answers** | 250 of 250 counting questions right with `ask()` on five current models, against 222 when the model reads the rows itself |
| **Safe to adopt** | Any JSON is valid JDogo, so readers accept both and you can switch one service at a time |

<img src="https://jdogo.dev/assets/readme/tokens.svg" alt="Prompt tokens for 60 production payloads: JDogo 111,674, TOON 161,677, JSON 240,541" width="100%">

<img src="https://jdogo.dev/assets/readme/answers.svg" alt="Counting and totals questions answered right of 250: JDogo ask() 250, model reading JDogo 222, model reading TOON 222" width="100%">

| | JSON | TOON 4.4 | **JDogo** |
|---|:---:|:---:|:---:|
| Tokens, 60 production payloads (o200k) | 240,541 | 161,677 | **111,674** |
| Exact round trips, 200 cases | 200 | 192 | **200** |
| Keys written once per table | | ✓ | ✓ |
| Compresses step, prefix, constant and repeated-value columns | | | ✓ |
| Sends JSON when that is cheaper (`optimize()`) | | | ✓ |
| Computes answers locally and checks them (`ask()`) | | | ✓ |

Every case, model call and measurement: [jdogo.dev/benchmarks](https://jdogo.dev/benchmarks).

## Install

Import the BOM once, then add the modules you need without versions:

```xml
<dependencyManagement>
  <dependencies>
    <dependency>
      <groupId>dev.jdogo</groupId>
      <artifactId>jdogo-bom</artifactId>
      <version>3.0.1</version>
      <type>pom</type>
      <scope>import</scope>
    </dependency>
  </dependencies>
</dependencyManagement>

<dependencies>
  <dependency>
    <groupId>dev.jdogo</groupId>
    <artifactId>jdogo-core</artifactId>
  </dependency>
</dependencies>
```

Gradle:

```kotlin
implementation(platform("dev.jdogo:jdogo-bom:3.0.1"))
implementation("dev.jdogo:jdogo-core")
```

## Quick start

```java
import com.jdogo.JDogo;

String text = JDogo.encode(orders);
Object back = JDogo.decode(text);   // equals orders
```

```text
@id+,customer,status,total
1001,Customer 0,shipped,20
1,Customer 1,pending,25
1,Customer 2,shipped,30
...
```

The header names each column once. `id+` stores the step between rows instead of every id.

### Send whichever format is cheaper

```java
OptimizeResult r = JDogoAI.optimize(rows);
r.text();      // JDogo, or JSON when the model's instruction would cost more than JDogo saves
r.receipt();   // a Receipt: chosen format, reason, tokens of each candidate, tokens saved after the instruction
```

### Exact answers with `ask()`

Models are good at understanding a question and bad at counting rows. `ask()` splits the work: the model writes a short expression, and JDogo computes the answer locally over every row.

```java
JDogoAI.AskResult res = JDogoAI.ask("How many orders are pending?", orders, prompt -> callModel(prompt));

res.answer();      // 3
res.expression();  // count where status = "pending"
res.rowRefs();     // [1002, 1004, 1006]  the rows behind the answer
res.check();       // "passed": a second, independent evaluator agrees
```

### The API and its stability

The stable core is the same five calls in every JDogo SDK:

| Call | Module | Does |
|---|---|---|
| `JDogo.encode(value)`, `JDogo.encode(value, EncodeOptions)` | `jdogo-core` | Data (maps, lists, records, beans) to JDogo text. `Mode.READABLE` keeps full keys for logs; `Mode.TYPED` adds a marker line; `timeDeltas` writes timestamp columns as differences. |
| `JDogo.decode(text)` | `jdogo-core` | JDogo text, or any JSON, back to maps, lists and scalars. Invalid text throws `JDogoDeserializationException`; limits throw `SecurityLimitExceededException`; both are `JDogoException`s. |
| `JDogo.decode(text, Order.class)`, `JDogo.decodeList(text, Order.class)` | `jdogo-core` | The same, into your own records and beans. |
| `JDogoAI.optimize(value)` | `jdogo-ai` | The cheaper of JDogo and JSON for a prompt, with a typed `Receipt`. |
| `JDogoAI.ask(question, rows, llm)` | `jdogo-ai` | An answer computed over your rows, with the expression, the rows used and an independent check. `AskOptions` turns on group-by. |
| `JDogoAI.onReceipt(listener)` | `jdogo-ai` | Log or export every `optimize` receipt. |

`JDogoMapper` adds configurable limits, generic types and streams. Everything else is marked: `@Beta` (may change in a minor release: the optimizer engine, compute, tokenizers, `JDogoAI.analyze`), `@Experimental` (context sync) or `@Internal` (codec internals such as `DocCodec`; may change in any release). Unmarked code in the documented packages is stable until the next major version.

Upgrading from 2.x: see the [changelog](CHANGELOG.md#300---2026-12-05).

### Agents and MCP

```bash
java -jar jdogo-cli-3.0.1.jar mcp start                          # MCP server with eight tools, including exact compute
java -jar jdogo-cli-3.0.1.jar mcp proxy -- <any MCP server command>   # shrink another server's large JSON results
```

`mcp proxy` sits in front of any stdio MCP server and rewrites only the model-facing text of large JSON results into JDogo, when that is cheaper with the instruction included. Everything else passes through byte for byte.

### Kotlin

Add `jdogo-kotlin` next to `jdogo-core` (Kotlin 2.0 and newer):

```kotlin
import com.jdogo.kotlin.*

data class User(val id: Long, val name: String, val active: Boolean = true)

val text = users.toJDogo()                      // or toJDogo(mode = JDogo.Mode.READABLE)
val back = text.decodeJDogo<List<User>>()       // plain data classes; missing keys take their defaults
val tree = text.decodeJDogo<Any?>()             // maps, lists and scalars

// with jdogo-ai on the classpath
val (prompt, receipt) = optimize(rows, tokenBudget = 4_000)
val res = ask("How many orders are pending?", orders) { p -> client.complete(p) }   // suspend; askBlocking for plain code
```

`ask` is a `suspend` function, so the lambda can call an async client; it needs no coroutines library. `askBlocking` takes a plain function.

For configurable limits and streams, the mapper has reified extensions too:

```kotlin
package com.example

import com.jdogo.api.JDogoConfig
import com.jdogo.core.mapper.JDogoCoreMapper
import com.jdogo.kotlin.decode
import com.jdogo.kotlin.decodeList

@JvmRecord
data class User(val id: Long, val username: String, val active: Boolean)

// The mapper only creates classes from allowed packages; allow yours once.
val mapper = JDogoCoreMapper.create(JDogoConfig.builder().allowPolymorphicPrefix("com.example.").build())

val text = mapper.encode(User(100, "kotlin_dev", true))   // {id:100,username:kotlin_dev,active:true}
val user: User = mapper.decode(text)
val users: List<User> = mapper.decodeList("@id,username,active\n1,alice,true\n2,bob,false")
```

`mapper.read<T>(reader)` and `mapper.read<T>(inputStream)` read from a stream. On Android, the same modules work from Kotlin or Java.

## Modules

| Artifact | What |
|---|---|
| `jdogo-core` | `JDogo` (encode, decode), `JDogoMapper` (your classes and records), streaming reader and writer, columnar reader, schemas |
| `jdogo-ai` | `JDogoAI` (`optimize`, `ask`, `onReceipt`), the optimizer engine, compute, cost estimates, o200k and cl100k token counts (add `com.knuddels:jtokkit` for exact counts; otherwise they are estimated) |
| `jdogo-spring-boot-starter` | `application/jdogo` content negotiation for Spring MVC |
| `jdogo-jackson` | Jackson tree codec |
| `jdogo-kotlin` | Kotlin extensions (Kotlin 2.0 and newer): `toJDogo()`, `decodeJDogo()`, reified `decode<T>`, and `optimize` / `ask` with named arguments when `jdogo-ai` is present |
| `jdogo-mcp` | MCP server and MCP proxy |
| `jdogo-context`, `jdogo-context-redis` | Context sync (experimental): versioned snapshots, deltas, HMAC-signed envelopes; in-memory and Redis stores |
| `jdogo-cli` | The `jdogo` command: `compact`, `decode`, `tokens`, `cost`, `diff`, `schema`, `validate`, `benchmark`, `mcp` |
| `jdogo-bom` | Keeps every JDogo module on the same version |

## Between services

The same text that saves tokens is a compact wire format for APIs, queues and files: two thirds fewer bytes than minified JSON across 200 test payloads, a third fewer after gzip, smaller than Avro after gzip, and no schema for both sides to agree on. Every JDogo SDK, in eleven languages, reads what this one writes.

```xml
<!-- Spring MVC: controllers stay as they are; Accept: application/jdogo gets JDogo, every other client keeps JSON -->
<dependency>
  <groupId>dev.jdogo</groupId>
  <artifactId>jdogo-spring-boot-starter</artifactId>
</dependency>
```

The version comes from the BOM above. For queues and files, `JDogo.encode` and `JDogo.decode`; the streaming reader and writer handle tables too large for memory row by row. Measurements and the rollout: [Service-to-service transfer](https://jdogo.dev/docs/use-transfer).

## One format, ten languages

This library implements **JDogo spec 2.3.2** and is the reference the shared fixtures are generated from. It writes the same bytes as the nine other JDogo SDKs, which is checked on every change by those fixtures and by cross-language fuzzing.

| Language | Package |
|---|---|
| Java 17+ and Kotlin | `dev.jdogo:jdogo-core` on [Maven Central](https://central.sonatype.com/artifact/dev.jdogo/jdogo-core) |
| Python | `pip install jdogo` |
| TypeScript / JavaScript | `npm install jdogo` |
| Go | `go get github.com/jdogo-dev/jdogo-go/v3` ([jdogo-go](https://github.com/jdogo-dev/jdogo-go)) |
| Dart and Flutter | `dart pub add jdogo` ([jdogo-dart](https://github.com/jdogo-dev/jdogo-dart)) |
| Swift | Swift Package Manager ([jdogo-swift](https://github.com/jdogo-dev/jdogo-swift)) |
| C# and .NET | `dotnet add package JDogo` ([jdogo-csharp](https://github.com/jdogo-dev/jdogo-csharp)) |
| Rust | `cargo add jdogo` ([jdogo-rust](https://github.com/jdogo-dev/jdogo-rust)) |
| PHP | `composer require jdogo/jdogo` ([jdogo-php](https://github.com/jdogo-dev/jdogo-php)) |
| Ruby | `gem install jdogo` ([jdogo-ruby](https://github.com/jdogo-dev/jdogo-ruby)) |

The Go, Dart, Swift, C#, Rust, PHP and Ruby SDKs are the codec, with the same `encode` and `decode`; the AI features (`ask()`, the prompt builder, the optimizer, MCP) are in Java, Python and TypeScript.

## Learn more

- [Java guide](https://jdogo.dev/docs/java) and [integrations](https://jdogo.dev/docs/integrations): Spring Boot, Jackson, Kotlin
- [MCP](https://jdogo.dev/docs/mcp): the server, its tools and the proxy
- [Playground](https://jdogo.dev/playground) and [benchmarks](https://jdogo.dev/benchmarks)
- [Release notes](https://jdogo.dev/docs/release-notes)

## Development

```bash
git clone --recurse-submodules https://github.com/jdogo-dev/jdogo-java
cd jdogo-java
mvn -q verify
```

Contributions are welcome: see [CONTRIBUTING](https://github.com/jdogo-dev/.github/blob/main/CONTRIBUTING.md). Please report security issues privately, as described in [SECURITY](https://github.com/jdogo-dev/.github/blob/main/SECURITY.md).

## License

[Apache License 2.0](https://www.apache.org/licenses/LICENSE-2.0)
