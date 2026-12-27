# NeoForge work checklist

Baseline for 7A and 7B is economy 93be4d10, Realty 375f5e64, Framework 35ca975, Elements Economy 4dcf217 and Vault ada5015. Compare with economy 6b7e02ae, Realty 56098ab5, Framework bfdfb11, Elements Economy 7c50c74 and Vault 2f50634. Preserve shared upstream sources and Elements shop mechanics.

## 7A · Realty

- [x] Roll back pre-payment balance failures for buys, rentals and extensions. No blind retries after payment.
- [x] Clear prior access after successful changes, including sweeps and vacant children.
- [x] Keep buyer party and child landlord on recovered sales.
- [x] Record tests, commits and remaining risks.

## 7B · Business and Elements

- [x] Keep failed membership validation private.
- [x] Recheck staff authority and stale shop editing sessions.
- [x] Detach incompatible stock vaults when ownership changes.
- [x] Record tests, commits and remaining risks.

## Evidence through 26 December 2026

| Batch | Changes | Verification |
|---|---|---|
| 7A | Realty `bd86e469`, parent `7cf87f6f` | 876 backend tests with Docker MariaDB 11.7 and 41 NeoForge tests. The mod shadow jar built. |
| 7B | Elements Economy `1813cf6`, parent `866964e2` | Business build passed 799 tests including chat cancellation. Elements passed two authority and vault tests. The 1.21.1 jar and five versioned jar targets built with local Vault `ada5015`. |

The Gradle XML reports for these suites contained zero skips, errors or failures. Run the following from the indicated checkout. The Elements wrapper uses Java 21. For isolated builds, pass the same `-Dmaven.repo.local=<absolute-directory>` to both Elements commands.

- Realty uses `gradlew :realty-neoforge:build :realty-backend:test --rerun`. The backend suite ran against a disposable Testcontainers database. The last adapter edits were checked with the same build using the unchanged backend result.
- Hibernia uses `gradlew :business:build`. The new test boots the Minecraft registries and uses mocked server events.
- Elements Vault uses `gradlew -p versions publishToMavenLocal` for additional targets. Elements Economy uses `gradlew build`. The 1.21.1-only path uses `gradlew :jarJar :check` and the sibling Vault checkout. Restrict substitution to the unqualified Minecraft 1.21.1 Vault version to avoid mixing mappings.

## 7C · Financial recovery, shutdown and tax settlement

Economy baseline 48478ec9. Implementation 23f69770. The changes stay in Treasury. No schema migration, public Elements API change or worker count increase.

- [x] Commit principal, required tax and sale together. Refuse failed tax before inventory reservation. Defer cycle reporting and notices until commit.
- [x] Check the payment transaction, price and tax posting before accepting delivery evidence. Require all three records absent for automatic retirement of explicitly read-only unpaid intents.
- [x] Protect committed tax from stale stock updates. Allow old receipts to restore missing tax metadata with matching ledger credit. No historical backfill or automatic money or item replay.
- [x] Close admission, bound shutdown waits and finish outstanding callbacks once. Preserve evidence and report uncertain in-flight transfers for review.
- [x] Run `gradlew :treasury:build --offline` with 923 passing tests in 117 suites, zero skips and zero errors on the unchanged rerun. The first run had one MariaDB lock timeout truncating a seed table during test setup in `TaxApiCollectIT`. MariaDB tests cover failed tax, declined reservation, commit, duplicate payment and journal replay. Worker tests simulate an unresponsive driver and late completion.

## Live verification still open

No Minecraft server, player clients or existing server database were used for 7A through 7C. Automated checks do not cover the following combinations.

- [ ] Interrupt the balance read after buy, rent and extension reservation. Confirm prior title, dates, offers, history and ledger. If rollback itself fails, inspect the underlying exception and reconcile manually.
- [ ] Compare live and sweep completion for personal, group and account buyers. Confirm WorldGuard, rent destinations and occupied versus vacant children after sync and restart. A failed persistent access cleanup is logged for manual repair. Verify stored grants before resyncing.
- [ ] Verify revoked and unreachable firm membership with a bystander and chat spy. Check a normal private message and deliberate channel exit.
- [ ] Verify admin conversion, demotion and revoked access in open pricing and text prompts. The retained owner still needs admin permission. Other editors also need permission to manage others' shops.
- [ ] Verify physical vault stock on owner reassignment, chunk return and restart. Historical mismatched links are ignored. No bulk data rewrite was performed.

- [ ] 7C live follow-up with 6F. Interrupt a taxed purchase at commit and during shutdown. Verify the ledger, sale, inventory saves and journal after restart. Review ambiguous outcomes manually before retrying. Older trades with no tax posting or receipt still require inspection.

## Deferred

- [ ] 7D consumer, command and event parity
- [ ] 7E game-thread SQL and performance
- [ ] 6F remains separate. Investigate AE2 persistence, automation during settlement, two-client purchases alongside transfers, concurrent redirects and business accounts, chunk-load spikes and interrupted database soak tests with restarts. Keep two workers.
- [ ] 7F full regression
