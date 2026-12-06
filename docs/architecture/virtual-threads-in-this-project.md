# Virtual Threads in This Project

Moved to TTA: [Virtual threads](https://github.com/svene/2026-12-06_tta/blob/main/docs/techniques/virtual-threads/README.md) (rules, how it got here) and
[Virtual threads with Quarkus](https://github.com/svene/2026-12-06_tta/blob/main/docs/techniques/virtual-threads/quarkus.md) (Kafka, [async events](https://github.com/svene/2026-12-06_tta/blob/main/docs/techniques/virtual-threads/quarkus.md#async-events),
startup work, enforcement, testing, the pinning check, versions and limits).

State as of 2026-10-06: converted. Java 25 (`maven.compiler.release` 25, `.sdkmanrc`), Quarkus 3.33.
The demo-specific map stays here:

## What runs where

| Part | Runs on | How |
|
