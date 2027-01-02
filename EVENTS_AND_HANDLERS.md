# Events and Handlers

Architecture notes for the Bazaar Utils event system, aimed at contributors extending the mod.

Per-event field lists and usage examples live in the javadoc on each event class, next to the code they describe. This document covers the bus architecture, module/data-source registration, two-category event taxonomy, and the split between `EVENT_BUS` retained-UI refresh and pull-only `core/Generation` render memoization. For per-event detail, follow the links in the [event index](#event-index).

## Overview

There is a single event bus: SkyBlockAPI's `EventBus`. `BazaarUtils` grabs it once at startup:

```java
public static EventBus EVENT_BUS = SkyBlockAPI.getEventBus();
```

Mod events and SkyBlockAPI events flow through the same bus and share one priority ordering. A single module can subscribe to a mod event (`ContainerLoadedEvent`) and a SkyBlockAPI event (`ChatReceivedEvent.Post`) with the same `@Subscription` annotation.

## Module & Data Source Registration

You never register listeners or maintain module lists by hand. Classes are discovered at compile time by the annotation processor (`:processor`) via `@BazaarUtilsBinding`-meta-annotated annotations:

- **`@BazaarUtilsModule`** — standard modules initialized in `InitPhase.PRE`, `InitPhase.MAIN`, or `InitPhase.LATE` (`onRepoReady()`). Any `@Subscription` methods are registered automatically when the module is instantiated.
- **`@DataSource`** — domain data sources (chat, GUI, remote API, lifecycle) that own market/order state mutations, audit logging, request reconciliation, and domain event emission.
- **`@Command`** — client commands registered during client initialization.

Note: never place two `@BazaarUtilsBinding`-meta-annotated annotations on the same class.

## Predicates

Guards are expressed as annotations and evaluated by the bus before a handler runs:

- [`@OnlyWhenEnabled`](src/main/java/com/github/mkram17/bazaarutils/events/predicates/OnlyWhenEnabled.java) — runs only when the listener's `ToggleableFeature.isEnabled()` is true.
- [`@OnlyBazaarScreen(...)`](src/main/java/com/github/mkram17/bazaarutils/events/predicates/OnlyBazaarScreen.java) — runs only on matching bazaar screens (`value`, `any = true`, `except`, or `useConstraintsInterface = true`).
- [`@OnlyCurrentProfile`](src/main/java/com/github/mkram17/bazaarutils/events/predicates/OnlyCurrentProfile.java) — runs only when a `ProfileScoped` event matches the active `ProfileKey`.

The mod also uses SkyBlockAPI's built-in predicates (`@OnlyOnSkyBlock`, `@OnRepoStatus`, `@TimePassed`, `@IgnoreFiller`). Predicates are compiled once at registration time via `EventPredicateProvider` services declared in `src/main/resources/META-INF/services/tech.thatgravyboat.skyblockapi.api.events.base.EventPredicateProvider`.

## Priorities, Sealed Hierarchies, and `inherited = true`

- **Lower priority values run first.** [`Priority.FIRST`](src/main/java/com/github/mkram17/bazaarutils/core/Priority.java) (`Integer.MIN_VALUE`) runs before everything; `Priority.LAST` (`Integer.MAX_VALUE`) runs last. Prefer named tiers (`FIRST`, `HIGHEST`, `HIGH`, `NORMAL`, `LOW`, `LOWEST`, `LAST`) over raw integers.
- **Sealed event families use `abstract sealed class`.** SkyBlockAPI's `EventBus` dispatches strictly by exact runtime class and only accepts classes extending `SkyBlockEvent`. Multi-variant families (`UserOrderEvent`, `OrderChatEvent`, `OrderRejectionEvent`, `InstantDealChatEvent`) are therefore modeled as `public abstract sealed class ... extends SkyBlockEvent` with `public static final class` leaf variants. Subscribers subscribe to the concrete leaf class they care about (or to each leaf variant when handling the full family).
- **Abstract base `@Subscription` methods require `inherited = true`.** The bus only scans methods declared directly on the concrete class unless `inherited = true` is set.

## Two-Category Event Taxonomy & Reactive UI Edge

Bazaar Utils separates **push events** from **fine-grained reactive UI state**:

1. **Market & Domain Push Events** — emitted by `@DataSource` modules and domain monitors on state transitions:
   - **Market data**: [`BazaarDataUpdateEvent`](src/main/java/com/github/mkram17/bazaarutils/events/bazaar/data/BazaarDataUpdateEvent.java) is the single unified market update event (for both single-product mutations and batched API/screen/expiry sweeps). It carries two distinct sets — `bookChangedProducts` (L2 order-book structure changed) and `summaryChangedProducts` (API summary metrics changed) — so book-only consumers (`UserOrderHandler`) ignore summary-only ticks without churn.
   - **User orders & positions**: [`UserOrderEvent`](src/main/java/com/github/mkram17/bazaarutils/events/bazaar/UserOrderEvent.java) (order lifecycle transitions) and [`UserOrderPositionEvent`](src/main/java/com/github/mkram17/bazaarutils/events/bazaar/UserOrderPositionEvent.java) (competitive standing transitions fired by `UserOrderHandler`).
   - **Activity**: [`BazaarActivityRecordedEvent`](src/main/java/com/github/mkram17/bazaarutils/events/bazaar/activity/BazaarActivityRecordedEvent.java) and [`BazaarActivityPrunedEvent`](src/main/java/com/github/mkram17/bazaarutils/events/bazaar/activity/BazaarActivityPrunedEvent.java) (both `ProfileScoped`).
2. **Retained UI (`EVENT_BUS` + direct `refresh(...)`) & Pull-Only `core/Generation` Memoization**
   - Retained Minecraft UI (`ItemModifiers` and `WidgetManager`) updates strictly via native `@Subscription` handlers and direct Render-thread calls: `ItemModifiers.refresh(modifier)` / `ItemModifiers.refreshAll()` (invoked by `RestrictionHelper`, `ToggleBookmarkButton`, `PriceHelpers`, `OrderStatusHighlight`, `OrderCoopHighlight`, and `BazaarUtilsConfig`) and `WidgetManager.refresh()` (invoked by `BookmarksStorage` and `BazaarUtilsConfig`). No `Signal.Scope`, `RenderInvalidator`, or `beforeRender` polling exists.
   - Hot-loop render caches (`UserOrdersOverlay`, `BazaarLimitsVisualizer`, `SearchBookmarkWidget` tooltips, `StackStateCache`, `SignInputHelper.WorkingValue`, `ItemModifiers.ModifierSnapshot`, and `RenderedOrdersAPI`'s live fallback) use strictly pull-only `core/Generation` + `core/GenerationKeyed` stamps (`capture`, `isCurrent`, `and`, `memoize`) with zero push subscriptions or cross-thread callbacks.
   - `BazaarDataQuery` exposes `generation()` (market-wide) and `generation(productId)` (backed by `ProductData.bookVersion()`). `ProductData.Snapshot` stays a pure immutable CAS structure with no notification fields.

## Event Index

| Event | Package | Purpose | Posted from |
|---|---|---|---|
| [`ContainerActionEvent`](src/main/java/com/github/mkram17/bazaarutils/events/minecraft/ContainerActionEvent.java) (`.Pre` / `.Post`) | `events.minecraft` | `.Pre` is cancellable/remappable before client prediction; `.Post` is read-only before wire send. | `ContainerActionDispatcher` |
| [`ContainerLoadedEvent`](src/main/java/com/github/mkram17/bazaarutils/events/minecraft/ContainerLoadedEvent.java) | `events.minecraft` | A chest GUI has fully loaded with server-authoritative slots past Hypixel's "Loading…" state. | `ContainerLoadedHandler` |
| [`ScreenChangeEvent`](src/main/java/com/github/mkram17/bazaarutils/events/minecraft/ScreenChangeEvent.java) (`.Pre` / `.Post`) | `events.minecraft` | The active Minecraft screen is changing. | `GuiMixin` |
| [`SignOpenEvent`](src/main/java/com/github/mkram17/bazaarutils/events/minecraft/SignOpenEvent.java) | `events.minecraft` | A sign-edit screen opened (excludes window resizes). | `ScreenManager` |
| [`ApiSnapshotEvent`](src/main/java/com/github/mkram17/bazaarutils/events/bazaar/remote/ApiSnapshotEvent.java) | `events.bazaar.remote` | Parsed Hypixel Bazaar API snapshot ready for `ApiSnapshotDataSource`. | `BazaarApiFetcher` |
| [`BazaarDataUpdateEvent`](src/main/java/com/github/mkram17/bazaarutils/events/bazaar/data/BazaarDataUpdateEvent.java) | `events.bazaar.data` | Unified market update carrying `bookChangedProducts` and `summaryChangedProducts` sets plus `BazaarDataOrigin`. | `ApiSnapshotDataSource`, `OrdersScreenDataSource`, `PageSummaryDataSource`, `OrderExpiryDataSource`, chat `@DataSource`s |
| [`UserOrderEvent`](src/main/java/com/github/mkram17/bazaarutils/events/bazaar/UserOrderEvent.java) | `events.bazaar` | `ProfileScoped` order lifecycle transitions (`.Placed`, `.PartiallyFilled`, `.Filled`, `.Claimed`, `.Expired`, `.Cancelled`, `.Flipped`). | `OrdersScreenDataSource`, `OrderExpiryDataSource`, chat `@DataSource`s, `FillInference` |
| [`UserOrderPositionEvent`](src/main/java/com/github/mkram17/bazaarutils/events/bazaar/UserOrderPositionEvent.java) | `events.bazaar` | `ProfileScoped` order competitive position transition (`.Best`, `.Tied`, `.Outdated`, `.Unknown`). | `UserOrderHandler` |
| [`BazaarActivityRecordedEvent`](src/main/java/com/github/mkram17/bazaarutils/events/bazaar/activity/BazaarActivityRecordedEvent.java) | `events.bazaar.activity` | `ProfileScoped` notification after `BazaarActivityRecorder` commits a new or updated `BazaarActivityRecord`. | `BazaarActivityRecorder` |
| [`BazaarActivityPrunedEvent`](src/main/java/com/github/mkram17/bazaarutils/events/bazaar/activity/BazaarActivityPrunedEvent.java) | `events.bazaar.activity` | `ProfileScoped` notification after retention pruning or explicit clear removes activity records. | `BazaarActivityStorage` |
| [`OrderChatEvent`](src/main/java/com/github/mkram17/bazaarutils/events/bazaar/chat/order/OrderChatEvent.java) | `events.bazaar.chat.order` | Parsed bazaar order chat messages (placed, filled, claimed, cancelled, flipped). | `BazaarChatHandler` |
| [`OrderRejectionEvent`](src/main/java/com/github/mkram17/bazaarutils/events/bazaar/chat/order/OrderRejectionEvent.java) | `events.bazaar.chat.order` | Parsed bazaar order rejection chat messages reconciled centrally by `OrderRequestAPI`. | `BazaarChatHandler` |
| [`FlipAllowedUnitPriceEvent`](src/main/java/com/github/mkram17/bazaarutils/events/bazaar/chat/order/FlipAllowedUnitPriceEvent.java) | `events.bazaar.chat.order` | Parsed max-flip-price server hint chat message. | `BazaarChatHandler` |
| [`InstantDealChatEvent`](src/main/java/com/github/mkram17/bazaarutils/events/bazaar/chat/market/InstantDealChatEvent.java) | `events.bazaar.chat.market` | Parsed instant buy / instant sell chat execution. | `BazaarChatHandler` |
