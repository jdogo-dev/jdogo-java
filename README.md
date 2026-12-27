<p align="center">
  <a href="https://jdogo.dev">
    <picture>
      <source media="(prefers-color-scheme: dark)" srcset="https://jdogo.dev/assets/readme/hero-dark.svg">
      <source media="(prefers-color-scheme: light)" srcset="https://jdogo.dev/assets/readme/hero-light.svg">
      <img alt="JDogo: 67 tokens vs TOON 83 and JSON 121 for the same five records" src="https://jdogo.dev/assets/readme/hero.svg" width="100%">
    </picture>
  </a>
</p>

<p align="center">
  <a href="https://central.sonatype.com/artifact/dev.jdogo/jdogo-core"><img src="https://raw.githubusercontent.com/jdogo-dev/jdogo/main/docs/images/readme/badges/maven.svg" alt="Maven Central 3.1.1"></a>
  <a href="https://jdogo.dev/docs/java"><img src="https://raw.githubusercontent.com/jdogo-dev/jdogo/main/docs/images/readme/badges/java-ver.svg" alt="Java 17+ | Kotlin"></a>
  <a href="https://github.com/jdogo-dev/jdogo-spec"><img src="https://raw.githubusercontent.com/jdogo-dev/jdogo/main/docs/images/readme/badges/spec.svg" alt="Spec 2.3.2"></a>
  <a href="https://www.apache.org/licenses/LICENSE-2.0"><img src="https://raw.githubusercontent.com/jdogo-dev/jdogo/main/docs/images/readme/badges/license.svg" alt="Apache-2.0"></a>
  <a href="https://jdogo.dev/docs/java"><img src="https://raw.githubusercontent.com/jdogo-dev/jdogo/main/docs/images/readme/badges/docs.svg" alt="Docs"></a>
  <a href="https://youtu.be/r4_eN3yPzdk"><img src="https://raw.githubusercontent.com/jdogo-dev/jdogo/main/docs/images/readme/badges/youtube.svg" alt="Watch Official Film"></a>
</p>

<p align="center">
  <strong>JDogo for Java & Kotlin</strong> — The reference implementation of Spec 2.3.2.<br>
  Half the LLM tokens, smaller than gzipped Avro, 100% lossless—with Spring Boot, Jackson, Kotlin, MCP, and CLI modules.
</p>

<p align="center">
  <a href="https://jdogo.dev/playground"><strong>Playground</strong></a> ·
  <a href="https://jdogo.dev/docs/java">Java Docs</a> ·
  <a href="https://jdogo.dev/docs/sdk/kotlin">Kotlin Docs</a> ·
  <a href="https://jdogo.dev/benchmarks">Benchmarks</a> ·
  <a href="https://jdogo.dev/docs/sdks">All 11 Languages</a>
</p>


<p align="center">
  <a href="https://youtu.be/r4_eN3yPzdk">
    <img src="https://raw.githubusercontent.com/jdogo-dev/jdogo/main/docs/images/readme/launch-film-thumb.jpg" alt="Watch JDogo 3.0 Official Launch Film on YouTube (−53.6% tokens, smaller than Avro, zero code changes)" width="85%">
  </a><br>
  <sub><a href="https://youtu.be/r4_eN3yPzdk">▶ Watch the official JDogo 3.0 launch film on YouTube (1:47)</a></sub>
</p>

---

## Install & Quick Start

<p align="center">
  <img src="https://jdogo.dev/assets/readme/demo-compress.gif" alt="Animated demo: JSON collapsing into compact JDogo from 121 tokens down to 67 tokens" width="100%">
</p>

**Gradle (Kotlin DSL):**
```kotlin
implementation(platform("dev.jdogo:jdogo-bom:3.1.1"))
implementation("dev.jdogo:jdogo-core")
// Optional: jdogo-ai, jdogo-kotlin, jdogo-spring-boot-starter, jdogo-jackson, jdogo-mcp
```

**Maven:**
```xml
<dependencyManagement>
  <dependencies>
    <dependency>
      <groupId>dev.jdogo</groupId>
      <artifactId>jdogo-bom</artifactId>
      <version>3.1.1</version>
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

```java
import com.jdogo.JDogo;

String text = JDogo.encode(orders);                     // compact table for LLMs or APIs
List<Order> back = JDogo.decodeList(text, Order.class); // typed decoding, every value exact
```

**Kotlin:**
```kotlin
val text = orders.toJDogo()
val back: List<Order> = text.decodeJDogo()
```

---

## Measured, not promised

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="https://jdogo.dev/assets/readme/tokens-dark.svg">
    <source media="(prefers-color-scheme: light)" srcset="https://jdogo.dev/assets/readme/tokens-light.svg">
    <img alt="Prompt tokens across 60 production payloads: JDogo 111,674 vs TOON 161,677 vs JSON 240,541" src="https://jdogo.dev/assets/readme/tokens.svg" width="100%">
  </picture>
</p>

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="https://jdogo.dev/assets/readme/wire-dark.svg">
    <source media="(prefers-color-scheme: light)" srcset="https://jdogo.dev/assets/readme/wire-light.svg">
    <img alt="Wire size after gzip across 200 payloads: JDogo 332 KB vs Avro 417 KB vs JSON 480 KB" src="https://jdogo.dev/assets/readme/wire.svg" width="100%">
  </picture>
</p>

- **−53.6% prompt tokens** vs. minified JSON and **−30.9%** vs. TOON 4.4 (`o200k`).
- **200/200 exact round trips** with `BigInteger` & `BigDecimal` precision.
- **250/250 exact counting answers** with `JDogoAI.ask()` (vs. `222/250` reading rows, **−94% tokens**).
- **30.8% smaller than gzipped JSON** and **20.5% smaller than gzipped Avro** between services.

---

## Core API (`jdogo-core` & `jdogo-ai`)

### Optimize prompts with receipts
```java
AutoCloseable stop = JDogoAI.onReceipt(r ->
    log.info("chosen={} saved={}%", r.chosen(), r.savedPercent()));

OptimizeResult res = JDogoAI.optimize(rows);
String promptPayload = res.text(); // JDogo, or JSON when JSON is cheaper
```

### Exact answers with `ask()`

<p align="center">
  <img src="https://jdogo.dev/assets/readme/demo-ask.gif" alt="Animated demo: jdogo.ask() using a schema card and local compute to get 250/250 exact answers at 94% fewer tokens" width="100%">
</p>

```java
AskResult res = JDogoAI.ask("How many orders are pending?", orders, callModel);
res.answer();     // 3
res.expression(); // count where status = "pending"
res.rowRefs();    // [1002, 1004, 1006]
res.check();      // "passed"
```

### Timestamps, limits, streaming & Spring Boot
```java
// Delta-encode UTC timestamps (+t / +t3):
String logs = JDogo.encode(events, new JDogo.EncodeOptions(JDogo.Mode.COMPACT, true));

// Spec 2.3.2 expansion-bomb protection is on by default (50M chars):
Object safe = JDogo.decode(untrustedText, JDogo.DecodeOptions.DEFAULT);

// Stream large tables row by row without loading the entire document into memory:
try (var reader = new JDogoStreamReader(Files.newBufferedReader(path))) {
    reader.forEachRow(row -> process(row));
}
```

**Kotlin (`jdogo-kotlin`):**
```kotlin
val (text, receipt) = optimize(rows)
val answer = ask("How many orders are pending?", orders) { prompt -> callModel(prompt) }
```

Add `dev.jdogo:jdogo-spring-boot-starter` and Spring MVC automatically serves `application/jdogo` to clients sending `Accept: application/jdogo` while every other client keeps JSON.

---

## Modules

| Artifact | What |
|---|---|
| `jdogo-bom` | Keeps all JDogo modules aligned on `3.1.1` |
| `jdogo-core` | `JDogo` (`encode`, `decode`), `JDogoMapper`, streaming & columnar readers, schemas |
| `jdogo-ai` | `JDogoAI` (`optimize`, `ask`, `onReceipt`), compute engine, tokenizers |
| `jdogo-kotlin` | Kotlin 2.0+ extensions (`toJDogo()`, reified `decodeJDogo<T>()`, `suspend ask`) |
| `jdogo-spring-boot-starter` | Zero-config `application/jdogo` content negotiation for Spring MVC |
| `jdogo-jackson` | Jackson tree codec |
| `jdogo-mcp` | MCP server (8 tools) and Spec 2.4 MCP proxy |
| `jdogo-cli` | `jdogo` CLI (`compact`, `decode`, `tokens`, `cost`, `diff`, `validate`, `mcp`) |
| `jdogo-context`, `jdogo-context-redis` | Experimental signed snapshot/delta context sync |

Full guides: **[jdogo.dev/docs/java](https://jdogo.dev/docs/java)** · **[jdogo.dev/docs/sdk/kotlin](https://jdogo.dev/docs/sdk/kotlin)** · **[All 11 languages](https://jdogo.dev/docs/sdks)**.

---

<details>
<summary><strong>Development & testing</strong></summary>

```bash
git clone --recurse-submodules https://github.com/jdogo-dev/jdogo-java
cd jdogo-java
mvn -q verify
```

</details>

## More from JDogo

This package is one part of JDogo. Around the same format:

- **MCP proxy, no code changes.** [`@jdogo/mcp-proxy`](https://github.com/jdogo-dev/jdogo-mcp-proxy) sits in front of any MCP server in Claude Code, Cursor or Codex: smaller tool results, big tables kept as handles the agent asks exact questions of, only the changes on later calls, exported files as handles (`lens`), and opt-in fresh answers in long sessions. Start with `npx -y @jdogo/mcp-proxy init --client codex` (or `claude`, `cursor`).
- **Exact answers.** The compute in this SDK is the same computation and check the proxy's `jdogo_ctx` and `lens` use: the model writes a query, JDogo computes it over every row and checks the result. See [grounded compute](https://jdogo.dev/docs/grounded-compute). Known issue in proxy 4.4.0: arithmetic between columns (`price * qty`) is done in floating point and can be off while the answer says checked; the fix is [in review](https://github.com/jdogo-dev/jdogo-mcp-proxy/pull/34).
- **Measured in long agent sessions.** With data that changed every turn, agents using the proxy's handles and refresh policy answered 316 of 432 questions correctly against 182 with raw JSON (Claude Haiku) and 90 of 96 against 76 (Codex); simulated workloads, limits on the [benchmarks page](https://jdogo.dev/benchmarks#lsTitle).
- **Try it** in the [playground](https://jdogo.dev/playground), or read the [docs](https://jdogo.dev/docs).

## License

[Apache-2.0](LICENSE)
