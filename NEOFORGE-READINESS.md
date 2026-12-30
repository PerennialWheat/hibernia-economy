# NeoForge 1.21.1 release readiness

**Recommendation after 11O and 11P** — proceed to staging with a matched candidate
after its [full workflow](https://github.com/PerennialWheat/hibernia-economy/actions/workflows/neoforge.yml)
passes. Production sign-off remains open. Match the run's head SHA to the candidate
and verify the checksums before testing. No deployment or public release is part of this review.

The measurements used economy base `6f5d1ad4` with the 11O changes, Realty `73bf1278`,
framework `feb469b5`, Elements Economy `70c7d116` and Vault `850a7c91`.
Use the checked-in gitlinks and workflow pins when rebuilding. Elements replaces ChestShop.
Keep the deferred Vault 1.1 merge separate. Use the [merge guide](NEOFORGE-DIVERGENCES.md)
for upstream changes and [installation guide](NEOFORGE-DEPLOY.md) for deployment.

## Passive automation

Separate local audit at checkout `882bd585`. The existing development jars carry
`gfdd12043e5cc` and include the 12B market diagnostics. Elements Economy was at
`70c7d116` and Vault at `850a7c91`. Two MCP players stayed online in a disposable
flat world on NeoForge 21.1.268 with MariaDB 11.4.5. This measures a dense loaded
market without purchases, chunk travel or third-party item movers.

The temporary fixture placed 512 downward hoppers over a 32 × 16 array of
barrels. Each phase lasted 1,600 ticks. At tick 600 each hopper received 100
diamonds, moving one every eight ticks for about 40 seconds, roughly 1,280
inserts per second. Both-direction shops had item holograms off. Only diamonds
moved in the eight-offer case. The last row repeats that case after restarting,
clearing the barrels directly and disabling signs in the disposable config.

| Setup | Idle mean ms | Moving mean ms | Moving peak ms | Moving ticks over 50 ms |
| --- | ---: | ---: | ---: | ---: |
| Plain barrels | 0.949 | 1.251 | 10.628 | 0 |
| One offer, signs on | 2.576 | 1.143 | 5.270 | 0 |
| Eight offers, signs on | 2.224 | 1.138 | 8.875 | 0 |
| Eight offers, signs off | 0.986 | 1.068 | 7.986 | 0 |

Figures use consecutive 100-tick server timing windows ending at ticks 400–600
and 900–1,400 respectively. Setup and the first 200 ticks after filling are
excluded. Initial placement and restart each had three ticks over 50 ms in
the first 100 ticks. Single sequential runs, JVM warmup and different inventory
paths limit comparisons. The smaller active shop means do not establish a
speedup over vanilla. Every phase ended with 51,200 diamonds in barrels,
100 each, and empty hoppers. The registry converged to 512 full diamond rows,
zero stock in all other offers and zero pending writes. Only the two starting
balance transactions existed and there were no shop sales.

**Registry freshness is the main issue.** In roughly one-second SQL samples,
17 one-offer rows still read zero when the highest read 99. With eight offers,
30 read zero when 423 already read 100. All 512 reached 100 two samples later.
With signs off, all barrels physically held 94 at tick 1,350. Surrounding SQL
samples had 29 zeros and 18 old values of 100 from before the direct clear.
The latter run mixes restart reconciliation and automation. The live status
command sampled 923 pending stock updates without retries, then zero after drain.

Treasury's `MarketWriter.flushStock` takes the first 64 pending map entries
on each pass with a 100 ms fixed delay. Coalescing limits duplicates but a
repeatedly refreshed prefix can delay later tokens indefinitely. All 47 extreme
values in the repeat fell in the last quarter when modeling Java UUID hash
iteration with 8,192 buckets. The live table size was not instrumented.
This supports unfair batching as a cause. A deterministic test should keep
early tokens changing while checking that later tokens progress before load stops.
Preserve latest-value coalescing and conditional removal after successful SQL.
This concerns directory freshness. No payment or delivery guarantees were tested.

**Allocation pressure.** In approximately 28 seconds of movement per phase,
JFR server-thread allocation samples weighted about 77 MB, 944 MB, 1,857 MB
and 1,047 MB respectively. These estimate allocations, not retained heap.
With signs off, about 528 MB traced to `Reflect.hasMethod` under
`ShopCapabilities.controller`, which enumerates methods even for ordinary
barrels. Cache method presence by class, never the controller position.
`ShopStock.room` appeared in both registry snapshots and sign availability
checks. `ShopDisplays.onTick` visits loaded shops once a second when players
are in the dimension. Test spreading that work across ticks while keeping
per-shop refresh frequency. Neither optimization was applied in this audit.

## 12C shop synchronization

The preceding audit is the baseline. The follow-up used both MCP clients,
NeoForge 21.1.268, MariaDB 11.4.5 and isolated development jars built on
`d0e186b9`. Vault `4e34dbf` incorporates upstream `716e75e` while preserving
the fork's offer extensions and version declarations. The workflow pins
Elements Economy `44b125d`. Only the 1.21.1 runtime was built and exercised.

| Test | Mean MSPT | Peak ms | Physical and final registry totals |
| --- | ---: | ---: | ---: |
| 512 shops, one offer | 1.226 | 11.032 | 51,200 |
| 512 shops, eight offers | 1.063 | 6.082 | 51,200 |
| 1,024 shops, eight offers, sustained | 1.772 | 42.369 | 860,160 |
| 1,024 after restart, concurrent purchases | 1.844 | 30.588 | 1,056,768 |

The first two rows use the same six moving windows as the baseline.
Idle means were 2.458 and 2.367 ms respectively. Neither tick time nor
allocation results support a blanket speedup. Approximate JFR server-thread
allocation weights over the same 28-second moving samples fell from 944 to
587 MB and 1,857 to 1,019 MB. Controller reflection left the leading
allocation sites. Capacity simulation and sign rendering remain significant.

The sustained test ran 67 consecutive 100-tick windows during three fills
of 280 diamonds per hopper, with zero ticks over 50 ms. These first three
runs used fair queueing before the bounded catch-up and vault availability
refinements. The final build repeated 15 moving windows after restart with
192 additional diamonds per hopper, also with zero ticks over 50 ms.
Totals come from physical sums, empty inputs and SQL. The second probe's
minimum counter capped at 999, so per-shop confirmation above that uses
the final SQL range of 1,032 to 1,032.

FIFO prevented the prior end-of-run starvation in these samples. The
512-shop eight-offer range reached 98?100 before converging. With 1,024
shops each stack boundary can change 8,192 rows. In the final replay the
sampled minimum stayed at 840 for seven one-second observations before
advancing. Do not interpret these measurements as a freshness guarantee.
The five-minute distributed recovery remains for silent edits.

A direct command on the second half of a double chest moved the listing
from 32 to 41. Two barrels shared a dispenser tagged as a vault. After
relinking one barrel to a distant vault, its listing fell from 77 to 32
when the vault became inaccessible and returned to 77 on reload. Automatic
restocking moved 45 items into the emptied shop and left the vault empty.
Both clients made simultaneous reciprocal $10 purchases before and after
restart. Four distinct sale transaction IDs recorded $2 total tax, both
balances ended at $9,999 and no ledger transaction was unbalanced.
The tagged inventory tests cover linkage, not a real Create multiblock.
No final modpack or auction tests were performed.

## 12D unattended shops

Compared the local 12C jars and 12D development builds on fresh flat worlds
with MariaDB, NeoForge 21.1.268, view and simulation distance four and two
MCP clients. Four force-loaded chunks held 1,024 barrels with eight offers
and a downward hopper each. Both runs first measured players near the market
horizontally, then teleported them roughly 400 blocks away in the same dimension.
Only the unattended phase moved items. Item previews were off for the benchmark.

| Stage | 12C mean MSPT | 12D mean MSPT | 12D maximum ms |
| --- | ---: | ---: | ---: |
| Nearby idle | 5.210 | 5.116 | 7.873 |
| Distant idle | 5.584 | 0.811 | 1.422 |
| Distant synchronized inserts | 1.760 | 0.923 | 26.420 |

Each mean uses consecutive 100-tick windows ending at ticks 600–1,000,
1,200–1,600 and 1,700–2,400 respectively. The transition window peaked at
269.015 ms before and 67.396 ms after. Returning peaked at 54.102 ms on
12D. Chunk generation and teleport work overlap these spikes. One run per
build cannot isolate their causes or establish a nearby speedup.

12C retained 1,024 text displays at distance. 12D retained zero and restored
1,024 on return. Each run placed 102,400 diamonds in barrels and SQL caught
up to 100 per listing. On 12D the remaining diamond capacity was 1,628 per
shop and the seven other offers each reported 1,600. During the initial
burst the writer reported 3,809 pending updates with the oldest waiting
2,561 ms, then 89 at 110 ms and eventually zero. These are samples.
Switching a shop to admin mode kept all eight offers active with unlimited
stock. Switching back restored 100 diamonds without duplicating rows.
After timing, we corrected sign height on hologram toggles. A fresh restart
restored all 1,024 signs. The sign moved from Y 64.425 to 64.1 and back.
Both clients saw the sign and only the client with previews enabled saw
the rotating item.

The fixture used vanilla barrels. Large modded slot limits need separate checks.

## 12D transition profile

On NeoForge 21.1.268 with Java 21, two Fabric MCP clients travelled together
between X 0 and 400 at Y -60 in a disposable flat world. Each stage ran four
round trips with 100 ticks between moves. View and simulation distance were
four. A temporary probe timed ServerTickEvent.Pre through Post, including
both teleport calls. Java Flight Recorder sampled the server thread at a
requested 2 ms interval. These windows exclude work between ticks and are
not directly interchangeable with the earlier server tick ring measurements.

| Stage | Departure peak ms | Return peak ms | Ticks over 50 ms / 800 |
| --- | ---: | ---: | ---: |
| Empty route, first visit included | 60.01 | 54.42 | 8 |
| 1,024 shops with hoppers, four market chunks pinned | 20.22 | 30.84 | 0 |
| Both endpoints pinned, hoppers present | 11.46 | 14.83 | 0 |
| Both pinned, hoppers removed | 5.19 | 8.24 | 0 |
| Both pinned, hoppers restored | 9.98 | 10.49 | 0 |

Both players teleported in the same tick. On the first departure the two
teleport calls took 54.33 ms combined. Allocation samples showed chunk
creation via ServerChunkCache.getChunk. Subsequent slow ticks included
ChunkMap.processUnloads and the first return included ChunkSerializer.write
under ChunkMap.save. All eight overruns occurred on that first round trip.
The empty route's other three round trips peaked at 24.13, 20.98 and
22.67 ms. The earlier 67 ms tick had no trace, so its exact cause remains
unknown. These runs used a fixed order and warmed terrain before adding
shops. They cannot rule out an additional cost on a cold market.

The market used eight offers per barrel and text signs with item previews
off. For the last three stages, both endpoints had an 11 by 11 square of
chunks forced loaded (242 total) to reduce chunk churn. This was a test
control only. During the first of those stages, 794 of 811 sampled return
stacks containing HopperBlockEntity also contained getEntities. These
samples describe call paths, not exclusive CPU time.

Over the last 60 ticks of each return window, mean tick time was 8.35 ms
with idle hoppers, 1.49 ms after removing them and 7.25 ms after restoring
them. All 1,024 signs returned. The flat world used default layers after
the server logged a missing layers setting. No items moved in this test.
A follow-up can hold hopper count fixed and vary sign visibility to isolate
the cost of display entities in the hopper search. Avoid changing hopper
behavior or forcing additional chunks in production based on this profile.

## Packet-only shop displays

The fork now sends vanilla item and text display packets directly to tracking
players. The detached models reserve Minecraft entity IDs without joining
the world. Late viewers receive full metadata. Existing viewers receive
dirty fields, including resets. Moving a display re-pairs its viewers.
The render cycle still spans 20 ticks. Server entity selectors, tracking
events and mods that depend on world entities no longer see these displays.

Using the [12E setup](#12e-display-and-hopper-costs), the two clients received
the expected counts in each phase while the server had zero display entities.
Both builds moved 61,440 diamonds. Times below are mean server event
milliseconds per tick. The baseline is the previous 12E after column.
Each row compares one run per implementation, not a production guarantee.

| Mode | Native idle | Packet idle | Native inserts | Packet inserts |
| --- | ---: | ---: | ---: | ---: |
| Neither | 0.97 | 0.94 | 1.89 | 1.64 |
| Signs | 7.01 | 1.09 | 2.91 | 1.44 |
| Both | 16.41 | 2.08 | 6.17 | 2.54 |
| Items | 9.26 | 1.95 | 4.32 | 2.96 |

With both enabled, idle p95 was 2.91 ms. Combined idle traffic dropped
from 165 to 52 KiB per 100 ticks. Switching all 1,024 shops from signs
to both raised transition traffic from 347 to 832 KiB over 40 ticks
because sign heights changed. Normal item rotation sends metadata only.

Both MCP clients verified separate preview preferences, rotating items,
signs, range changes and cleanup. Also checked dimension transfer, death,
reconnect, actual chunk unload and return, shop removal and a server
restart. A temporary packet counter initially failed on a closed channel.
After fixing the probe, the reconnect test passed with no duplicate
display IDs. A separate cold-start retest after adding the pending
preference check sent zero item spawns to the hidden player and 1,023
to the other after one shop was removed. The timing run preceded that
small preference fix. The headless market check verifies both spawn
types and checks for leaked tagged server entities.

## 12E display and hopper costs

Two Fabric MCP clients stayed 123 blocks below the market, inside tracking
range. The same four force-loaded chunks held 1,024 eight-offer barrels and
1,024 idle downward hoppers. The probe switched the two global display flags
in memory, verified entity counts, then inserted 12 diamonds per hopper in
each phase. Each build moved 61,440 diamonds. The flat world, Java 21,
NeoForge 21.1.268 and distance settings matched the transition profile.

| Mode | Idle before ms | Idle after ms | Inserts after ms | Both clients KiB idle after | Hopper search samples after |
| --- | ---: | ---: | ---: | ---: | ---: |
| Neither | 0.95 | 0.97 | 1.89 | 0.25 | 0 |
| Signs | 7.16 | 7.01 | 2.91 | 47.03 | 100 |
| Both | 15.29 | 16.41 | 6.17 | 165.06 | 261 |
| Items | 7.75 | 9.26 | 4.32 | 101.14 | 121 |
| Neither again | 0.90 | 0.99 | 1.54 | 0.23 | 2 |

Mean server event times cover 100 ticks after 40 transition ticks and
100 ticks after injection. The first setup tick of each insert was excluded.
Successful transfers put hoppers on cooldown, reducing searches. Outgoing
bytes include unrelated packets on both connections. The first 40 ticks
adding signs sent 664 KiB, adding previews sent 347 KiB and removing signs
sent 47 KiB. Flight Recorder counts are approximate three-second samples
from inside each idle window with both HopperBlockEntity and getEntities
on the server stack. They are not counts of calls.

The new comparison avoids serializing and hashing an unchanged rendered
item. There was no consistent speedup across these single runs. Hopper
searches dominated the both-on sample (261 of 311 execution samples).
Packet-only displays could eliminate those entities but would require us
to own per-player spawning, movement, metadata, removal and tracking across
chunk changes and reconnects. The [packet-only follow-up](#packet-only-shop-displays) now handles this tracking.

## 12F registry at 10000 shops

The probe added 8,976 single-offer barrels in 36 additional loaded chunks
with displays off. Each database ended with 10,000 shops, 17,168 active
offers and 17,168 distinct stock tokens. Comparing by location and item key
found no differences in visibility, hologram flags, stock or capacity.
The added shops produced 17,952 single-table UPDATE statements before and
8,976 after on the isolated MariaDB server. The two independent public API
setters remain available. This reduction applies only to flag publication.

During the second bulk load, 15,169 offers had reached SQL while delivery
status reported zero pending stock updates. Initial listing writes use a
different queue. All offers eventually published. The probe created 12
shops per tick, including block placement and registration. First-time
fixture construction exceeded 300 ms in both runs. These setup spikes are
excluded from idle figures. REST tests ran concurrently with part of the
second load, so elapsed publication times are not compared.

Both players submitted searches together. From clicking Search to observing
the results menu took 292 ms for diamond and 203 ms for emerald, including
40 ms polling and client/network latency. MariaDB 11.4.5 ANALYZE FORMAT=JSON
medians on the second database (five runs after one warmup) were as follows.

| Query | Median ms | Plan |
| --- | ---: | --- |
| Finder, 10,000 diamond offers | 15.54 | Scan and sort |
| Finder, 1,024 emerald offers | 2.34 | idx_shop_item and sort |
| Explorer REST directory, 50 rows | 8.77 | Scan and sort |
| Directory at offset 17,000 | 28.33 | Scan and sort |
| Emerald directory | 1.59 | idx_shop_item and sort |
| Directory count | 7.06 | Scan |

These are SQL timings for the mapper projections and filters, excluding
HTTP and browser rendering. One owner, skewed items and a warm database
limit generalization. The stock-dependent ordering uses computed values.
An extra simple item index would duplicate existing selective access.
Keep the current indexes and full finder results. Profile deep paging on
representative data before changing pagination or adding write overhead.

With 40 chunks loaded, both display switches off and the default 300-second
recovery cadence, a 600-tick sample during recovery averaged 0.82 ms with
a 1.11 ms p95 and a 1.81 ms maximum. The post-tick portion averaged 0.05 ms.
Samples included StockSchedule count and capacity work. The MariaDB
multi-table UPDATE counter stayed at 824 throughout the sample. This covers
30 seconds of steady recovery, not a full timed pass. No polling or worker
settings changed.

## 12G modded displays and stability

Tested economy `cf4cc68a` and Elements Economy `a255a60` on NeoForge
21.1.268 with two MCP clients, a flat world, view and simulation distances
of four, no spawn chunks and a disposable MariaDB instance. Both clients
had matching item mods. This focused test covers neither arbitrary custom
renderers nor clients missing the mod that registers an item.

Seven previews covered Create 6.0.10 (cogwheel, mechanical press, renamed
enchanted wrench and blaze burner), AE2 19.2.20 (Fluix Crystal and 64k
item cell) and Sophisticated Storage 1.6.33.2306 (diamond chest). The
registry retained the wrench name and Unbreaking II. Held-item `/find`
returned the correct coordinates for the wrench and crystal. The crystal
menu title exposed a namespaced key with a hash suffix.

The other 1,024 shops each started with one cogwheel or crystal in a
barrel. Move both players 400 blocks away and back every 200 ticks for
20 cycles. Insert four matching items per hopper 45 ticks after each
return. Then stay in range for 1,800 ticks, inserting four items every
100 ticks. All 58 inventory checkpoints matched the expected loaded
count and total. At steady state each connection tracked 1,031 items
and 1,031 signs. No duplicate live display IDs were observed.

| Server tick event interval | Ticks | Mean ms | p95 ms | p99 ms | Max ms |
| --- | ---: | ---: | ---: | ---: | ---: |
| Unload and return | 4,000 | 2.09 | 8.85 | 16.43 | 46.28 |
| In range with database interruption | 1,800 | 1.28 | 1.94 | 3.90 | 56.72 |

These are Pre to Post event timings including the probe, excluding work
outside that interval. The single interval over 50 ms occurred at step
410, before the database stop at step 1,144. During about 25 seconds
offline, the sampled retry backlog stayed at 1,024 stock updates despite
repeated inserts. Within 15 seconds of restart the backlog cleared.
Both materials had 512 active rows each, with minimum and maximum stock
153 (156,672 total). This tests stock publication only. Realty also
logged stale connection errors and its recovery was not exercised here.

Live heap after collection at cycles 0, 10 and 20 measured 585.6, 581.8
and 582.0 MiB near the shops and 584.0, 573.0 and 572.8 MiB away. Every
away snapshot had zero display fronts, audiences, hoppers and barrels.
Three disconnects with two intervening reconnects left zero audiences,
one server player and one network listener each time. Shop keys reached
2,062 while shop and registry row counts held at 1,031. Ownership of the
retained references remains unverified. The preview cache also stores
UUIDs until the preference store resets. This short run cannot exclude
growth with unique players or longer uptime.

Across the recording, 42 collections excluding forced heap inspections
accounted for 154 ms of pauses, with a maximum of 38.1 ms. Grouping JFR
server-thread allocation samples by the first matching stack frame put
`ShopDisplays.setSign` first among shop methods (about 1,215 MiB weighted
allocation, including codec work). This measures temporary allocation
volume across the recording, not retained memory.

### 12G follow-up

With Elements Economy `089f544`, both clients saw the formatted signs
and modded previews. Held-item searches showed Guild Wrench and Fluix
Crystal and returned their original shop locations. Query keys stayed
unchanged. Reconnecting with previews disabled produced 1,031 signs and
zero item spawns while the other client kept all 2,062 displays.
Re-enabling restored all items. Logout evicts the viewer's preview
preference and late reads skip offline players.

In a live heap dump after both disconnects, the remaining player was a
key in LuckPerms NeoForge 5.4.150's Caffeine contextsCache. Its compiled
InlineContextManager specifies 50 ms expiry after write. Expiry does not
guarantee immediate physical eviction. Excluding that cache edge from
the offline graph left no strong path from the scanned roots. This is
a single snapshot, not a long-duration leak test.

Repeated the 4,000-tick transition phase in the saved world, starting at
153 items per barrel. All 40 inventory checkpoints matched. All 1,024
registry rows ended at 233 each, with no duplicate live display IDs.
JFR allocation samples filtered to the two transition windows attributed
945 vs 29 MiB to setSign and 1,913 vs 759 MiB to ShopDisplays methods
combined. These are weighted estimates. Total sampled server-thread
allocation rose from 9,980 to 12,471 MiB across these runs. The world
state and warmup differed, so a whole-server speedup is unproven.

The repeat averaged 2.67 ms per Pre to Post interval (p95 8.19 ms,
maximum 116.39 ms). All 13 intervals over 50 ms occurred during the
first 200 ticks. The remaining 3,800 averaged 2.00 ms (maximum 32.31 ms).
On game upgrades verify the Display and TextDisplay invokers against
the mapped setters and repeat the two-viewer sign check.

## 12H transitions and shared vaults

Replayed the saved 12G world with two modded MCP clients and a disposable
database per run. The baseline used Hibernia `1021d4c3` and Elements
Economy `089f544`. Each run began with 1,024 automated barrel shops
(256 per chunk) plus seven preview shops. Each player moved 400 blocks
away and back every 200 ticks for six cycles. After the first six cycles,
link all 1,024 to one Create item vault, add a second offer to each, run
the two hopper tests below, then repeat six cycles. Each return inserts
four matching items per shop. The control repeated the initial six cycles
with the same blocks and inventories and an empty Elements store.

### Server tick event timings

Each cell is mean / p99 / maximum milliseconds between Pre and Post,
including the disposable probe. One run per build with JFR sampling.
The first transition starts within seconds of both players joining.

| Phase | Baseline | Updated |
| --- | ---: | ---: |
| First 200 ticks | 13.83 / 50.96 / 72.72 | 38.97 / 62.14 / 69.14 |
| Next 1,000 ticks | 2.36 / 19.15 / 31.81 | 7.05 / 50.01 / 51.02 |
| Register links and offers, 400 ticks | 3.26 / 11.62 / 17.25 | 3.17 / 9.03 / 14.05 |
| 1,024 hoppers, 360 ticks | 2.88 / 6.47 / 21.05 | 2.86 / 7.24 / 20.94 |
| Shared vault feed, 360 ticks | 2.84 / 6.04 / 10.08 | 2.88 / 6.45 / 7.60 |
| Six linked round trips, 1,200 ticks | 2.50 / 18.05 / 27.99 | 2.42 / 17.47 / 22.53 |

The first 1,200 ticks had 9 intervals above 50 ms before and 45 after.
For first-cycle intervals above 15 ms, 78/86 baseline and 403/429 updated
server-thread samples included Minecraft's `ChunkMap.processUnloads`.
The control peaked at 91.41 ms and had 20 intervals above 50 ms.
Its first-cycle samples included the same path 197 out of 209 times.
This confirms the stalls can occur without shops. It does not isolate
the build's contribution to the larger early count.
No interval exceeded 50 ms during either run's later 2,320 ticks. Leave
Minecraft chunk saving and unload ordering intact. The data supports
bounding shop work, without establishing a general TPS improvement.

### Registry and inventory checks

The collection pass now rotates through groups of up to 32 members at
a time, visiting at most 128 group members per tick and yielding against
the existing soft deadline. Individual locations still have their own
limits. The separate notification cap remains 32 per tick. Check chunk
residency once per distinct linked vault per 40-tick cycle. A hot group
keeps its place and a new hint covers members already visited. No change
to trade events, financial concurrency or silent-change recovery.

Both runs passed all 34 inventory checkpoints with no duplicate live
display IDs. Both clients ended with 1,031 signs and 1,031 previews.
Querying active rows about every 0.56 seconds gave these approximate
times from the start of each input to the first matching sample.

| Work | Baseline | Updated |
| --- | ---: | ---: |
| Add 1,024 second offers over 64 ticks | 7.4 s | 7.5 s |
| Feed four diamonds per shop from 63 to 67 | 3.0 s | 2.7 s |
| Feed 24 diamonds into the shared vault | 11.2 s | 11.2 s |

The last row includes roughly nine seconds of hopper movement. Each
diamond offer then reported 91 available (67 local plus the same 24
shared) and 2,597 capacity. Never sum shared stock as physical inventory.
Both original materials finished with 512 active rows each, 281 per row.
The latest status command reported 524 pending listings with zero pending
stock updates during initial publication. During the two feed tests the
sampled stock writer ages reached 28 and 91 ms respectively. Both queues
drained with zero retries. Writer age alone cannot measure end-to-end lag.

## Decisions before deployment

1. Check an isolated copy of the actual target backup for ledger discrepancies, missing sale
   rows, orphan previews and unresolved deliveries. Local historical fixtures are not evidence
   about the target data. Preserve manual review whenever an automatic replay could duplicate
   items or funds. Keep a restorable database and world backup from the same point.
2. Verify the exact modpack and client versions separately. Exercise inventory automation,
   permissions, menu rendering, forced chunk restoration and restart recovery. The current
   results cover a disposable server and selected integrations. Physical power loss and
   storage failure remain outside the JVM restart tests.
3. If government API keys are enabled, explicitly revoke credentials when removing access.
   An empty synchronized membership snapshot can leave a key usable under the upstream
   stale-sync rule. Verify the [key procedure](wiki/government-api-keys.md). Confirm a real
   AFK context provider if using salary exclusions. Check reverse proxy limits with real traffic.
4. Require the hosted MariaDB suites, headless multiplayer and restart checks on the
   candidate. Docker was unavailable on the local machine during this batch. Local evidence
   includes a separate MariaDB 11.4.5 instance, native server and Java tests. Monitor reset
   lock timeouts in Windows test runs. Review the [20 retained Paper fixtures](NEOFORGE.md#remaining-paper-fixtures-after-11l)
   if platform dependencies change.

## 11O measurements

Times are milliseconds from one Windows host with Java 21. Use these to reproduce and
compare changes on the same hardware. They are not capacity guarantees.

### Realty recorded access

A sample adds N player IDs and forgets the same N in two committed calls to
`recordAccessMembers`. Five warmups preceded 20 samples per size. The synthetic database
contained 10,002 regions with one contract each. This isolates synchronous SQL cost and
excludes WorldGuard edits, role resolution and network latency to a remote database.

| Members | Before median / p95 | After median / p95 |
| ---: | ---: | ---: |
| 1 | 5.47 / 6.02 | 5.44 / 5.93 |
| 25 | 9.98 / 11.13 | 6.11 / 6.81 |
| 250 | 41.19 / 49.33 | 9.28 / 11.81 |
| 1,000 | 146.25 / 155.70 | 17.09 / 18.58 |

A second run at 1,000 members measured 20.44 / 23.49. A MyBatis executor-only batch
measured 111.51 / 116.62. The selected implementation sends at most 250 UUIDs per SQL
statement, retains the single-member path and commits once per caller transaction.
It records additions before granting access and forgets removals after WorldGuard removal.
Overlap, duplicate insertion and a second region were checked against MariaDB. The
`PlotAccessTest` regression exercises the same cases. Mass changes across many regions
can still block ticks. Profile the real group distribution before introducing asynchronous
writes or changing the order of operations.

### Search, expiry and shop sorting

Each row uses five warmups and 50 measured calls. Realty used the MariaDB mapper with
5,001 priced freeholds and 5,001 vacant leaseholds, no tags or world filter, either
occupancy, and the first ten highest-priced results. The expiry scan had no due tenants.

| Operation | Median | p95 |
| --- | ---: | ---: |
| Search count | 19.26 | 20.46 |
| Search page | 31.03 | 33.82 |
| Expiry scan | 0.37 | 0.46 |
| Default shop order, 1,000 matches | 0.46 | 1.06 |
| Default shop order, 10,000 matches | 4.71 | 5.80 |
| Default shop order, 50,000 matches | 36.48 | 39.84 |
| Cheapest first, 50,000 matches | 36.08 | 41.95 |

Shop runs created fresh FindState instances over in-memory FoundShop lists with randomized
prices and distances. They exclude SQL, item rendering and cold JVM startup. Both search
and sorting already run off the game thread. Retain fresh results and current indexes.
Recheck repeated count queries under concurrent use and with realistic tag and occupied
lease distributions before adding caches or indexes.

### Chunk loading

With seed 1102, normal terrain, view and simulation distance 4, no players or shops, force
load a remote 8 by 8 chunk square from 8192,8192 to 8319,8319. Sample `tick query`
after 5.2 seconds, remove the ticket, verify the central position unloads and repeat.
Each sample covers 100 ticks. Idle p99 was 2.5 ms. First generation averaged 6.6 ms with
p95 34.0 and p99 80.0. Four reloads had p99 15.9, 11.8, 11.4 and 12.5 ms.

Java Flight Recorder sampled chunk management and serialization on the server thread and
terrain generation on workers. Two of 133 server-thread execution samples included
Hibernia, Elements or Realty frames. Sampling cannot assign the longest tick to one
method. The empty-world control can itself exceed 50 ms. Keep the registry recovery sweep
and compare against populated chunks on the deployment modpack before tuning it.

## 11P verification

The [mutation checks](NEOFORGE.md#mutation-checks-and-upstream-overrides) detected 271/283
common mutants, 51/51 in the selected Treasury rules and 37/37 in the selected Business
rules. Business initially detected 31/37. Discord invite boundaries and absent debit
periods account for the new coverage. Review changed and retained overrides in the
CI divergence report on every merge. See the [checklist](NEOFORGE-CHECKLIST.md)
for remaining deployment and monitoring work.
