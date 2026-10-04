# Architecture — Personal AI Attention Gateway v0.5

## Scope

Calls are explicitly out of scope.

v0.5 targets asynchronous attention surfaces:

- messaging notifications,
- collaboration alerts,
- email notifications,
- SMS notifications,
- generic Android app notifications,
- generic HTTPS/webhook-originated events,
- future desktop/browser/device adapters.

## Principle

The gateway does not become the user's personal-data warehouse or policy brain.

```text
source event -> normalize -> MCP Event -> personal AI -> bounded action -> source/device executor
```

The personal AI may use its own authorized context such as calendar, email, memory, or other connected services. The gateway neither owns nor requests that context.

## One backend, many adapters

```text
Android Notification Adapter ----\
Desktop Adapter ------------------\
Browser Extension ----------------->  ONE CONTROL PLANE  <----> ChatGPT / Dot
Webhook Adapter ------------------/
Future device adapter -----------/
```

The control plane is one service, not a microservice graph. Internally it contains:

1. event ingestion,
2. MCP event subscription/delivery,
3. pending-event correlation,
4. bounded action validation,
5. execution acknowledgement,
6. authentication.

## Event protocol

MCP event: `attention.requested`

A transient event may contain:

- `event_id`
- `channel`
- `kind`
- `device_id`
- `source_app`
- `actor`
- `preview`
- `thread_id`
- `allowed_actions`
- `deadline_at`

Only operational metadata required to correlate and execute the event is retained in `PendingEvents`. Actor/preview/thread content is not persisted there. Separately, the user-enabled Android capture trail intentionally appends notification content and final outcomes to the local `NOTIFICATION_LOG_PATH` text file on the Mac.

## Action protocol

Generic action vocabulary:

- `INTERRUPT`
- `DEFER`
- `AUTO_HANDLE`
- `DROP`

Each adapter advertises a subset. An action not in `allowed_actions` is rejected by the gateway.

Android notification v0.5 advertises only:

```text
INTERRUPT -> leave native notification visible
DEFER     -> dismiss notification for now
DROP      -> dismiss notification
```

`AUTO_HANDLE` requires an adapter that exposes a real, explicitly authorized actuator and is therefore not offered by the Android notification adapter.

## Async execution loop

v0.5 does not hold an HTTP request open while ChatGPT reasons.

1. Adapter posts event.
2. Gateway immediately returns `202` + `eventId`.
3. Gateway publishes the MCP event.
4. ChatGPT calls `execute_event_action` when ready.
5. Adapter polls for a decision during a bounded window.
6. Adapter executes the native action.
7. Adapter acknowledges execution.

If no decision arrives, Android fails open and leaves the original notification untouched.

## Data boundary

Persistent gateway state contains MCP event subscription/auth metadata.

Pending in-memory event state contains:

- event id,
- channel/kind/device id,
- opaque native reference,
- allowed actions,
- timestamps/expiry,
- chosen action,
- execution result.

It does not contain notification preview text or actor details.

This is data minimization, not a claim that gateway infrastructure cannot transiently process event bytes while relaying them to ChatGPT.

## Known platform limitation

Android's notification listener receives notifications after they are posted. v0.5 can react by dismissing a notification after the AI decision, but cannot promise that initial audio/haptic interruption was prevented. A future pre-alert product would require a different Android/OEM/system-level control strategy.
