# ChatGPT / Dot setup — v0.5

The MCP server exposes:

- `server/discover`
- `events/list`
- `events/subscribe`
- `events/unsubscribe`
- `tools/list`
- `tools/call`

The advertised event is:

```text
attention.requested
```

Suggested instruction for the subscribed Work chat or Dot:

> Subscribe to `attention.requested`. When an event arrives, decide whether it deserves my attention using the context and connected services already available to you when relevant. Do not send source data back to the gateway. Choose exactly one action from the event's `allowed_actions` and call `execute_event_action`. Prefer `DEFER` over `DROP` when the item may still matter later. Do not choose `AUTO_HANDLE` unless the event explicitly offers it and the requested handling is within the capability the user authorized.

The gateway does not instruct ChatGPT to call Gmail, Calendar, or any other particular plugin. ChatGPT decides what context is useful inside its own environment.

For local testing, `SKIP_CALLBACK_VERIFICATION=1` disables public callback verification. Do not use that setting on an internet-facing deployment.
