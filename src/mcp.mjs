import crypto from 'node:crypto';
import { SubscriptionStore, matchesSubscription } from './subscriptions.mjs';
import { parseWhsec, signStandardWebhook, validatePublicHttpsUrl, randomId } from './utils.mjs';

export const EVENT_NAME = 'attention.requested';

export function eventDefinition() {
  return {
    name: EVENT_NAME,
    description: 'A connected surface has a new asynchronous attention event and is asking the user\'s personal AI what should happen. Use the user\'s existing ChatGPT context and connected services when relevant, then call execute_event_action.',
    delivery: ['webhook'],
    inputSchema: {
      type: 'object',
      properties: {
        channel: { type: 'string', description: 'Optional channel filter such as whatsapp, slack, email, sms, notification, or webhook.' },
        kind: { type: 'string', description: 'Optional event kind filter such as message, notification, mention, alert, or task_update.' },
        device_id: { type: 'string', description: 'Optional device filter.' }
      },
      additionalProperties: false
    },
    payloadSchema: {
      type: 'object',
      properties: {
        event_id: { type: 'string' },
        channel: { type: 'string' },
        kind: { type: 'string' },
        device_id: { type: 'string' },
        actor: {
          type: 'object',
          properties: { id: { type: 'string' }, display_name: { type: 'string' }, is_known: { type: 'boolean' } },
          additionalProperties: false
        },
        preview: { type: 'string', description: 'Optional transient preview supplied by the source. It is delivered to the subscribed AI but is not persisted by the gateway.' },
        source_app: { type: 'string', description: 'Optional source application/package identifier.' },
        thread_id: { type: 'string', description: 'Optional transient conversation/thread identifier.' },
        requested_action: { type: 'string' },
        allowed_actions: { type: 'array', items: { enum: ['INTERRUPT', 'DEFER', 'AUTO_HANDLE', 'DROP'] } },
        deadline_at: { type: 'string' }
      },
      required: ['event_id', 'channel', 'kind', 'device_id', 'allowed_actions'],
      additionalProperties: false
    }
  };
}

export function toolDefinitions() {
  return [
    {
      name: 'execute_event_action',
      description: 'Choose the final bounded action for a pending asynchronous attention event after reasoning with the user\'s ChatGPT context and any user-authorized connected services. The gateway does not make the policy decision itself.',
      inputSchema: {
        type: 'object',
        properties: {
          event_id: { type: 'string' },
          action: { enum: ['INTERRUPT', 'DEFER', 'AUTO_HANDLE', 'DROP'] },
          reply_text: { type: 'string', description: 'Required for AUTO_HANDLE when the event offers a direct-reply actuator. Maximum 500 characters.' },
          note: { type: 'string', description: 'Optional short audit note. Do not include private source contents.' }
        },
        required: ['event_id', 'action'],
        additionalProperties: false
      }
    },
    {
      name: 'get_event_status',
      description: 'Check whether a pending event is still actionable and whether an action has already been recorded. Returns operational metadata only.',
      inputSchema: {
        type: 'object',
        properties: { event_id: { type: 'string' } },
        required: ['event_id'], additionalProperties: false
      }
    }
  ];
}

function rpcResult(id, result) { return { jsonrpc: '2.0', id, result }; }
function rpcError(id, code, message, data) { return { jsonrpc: '2.0', id, error: { code, message, ...(data ? { data } : {}) } }; }

export class McpGateway {
  constructor({ pending, subscriptions = new SubscriptionStore(), skipVerification = process.env.SKIP_CALLBACK_VERIFICATION === '1' } = {}) {
    this.pending = pending;
    this.subscriptions = subscriptions;
    this.skipVerification = skipVerification;
  }

  // Lifecycle logging is deliberately limited to operational metadata. Do not log
  // callback URLs, webhook secrets, notification previews, actors, or audit notes.
  log(event, details = {}) {
    const suffix = Object.entries(details)
      .filter(([, value]) => value !== undefined && value !== null)
      .map(([key, value]) => `${key}=${JSON.stringify(value)}`)
      .join(' ');
    console.info(`[mcp] ${event}${suffix ? ` ${suffix}` : ''}`);
  }

  async handle(body, owner) {
    const { id = null, method, params = {} } = body || {};
    if (method === 'server/discover') {
      this.log('discovery requested');
      return rpcResult(id, {
        resultType: 'complete',
        supportedVersions: ['2026-07-28'],
        capabilities: { tools: {}, events: {} },
        instructions: 'This gateway owns no email/calendar context and makes no user policy decisions. Subscribe to attention.requested; when an event arrives, reason using the user\'s ChatGPT context and connected services, then call execute_event_action with exactly one bounded action.'
      });
    }
    if (method === 'events/list') {
      this.log('event catalog requested', { event: EVENT_NAME });
      return rpcResult(id, { events: [eventDefinition()] });
    }
    if (method === 'tools/list') {
      this.log('tool catalog requested');
      return rpcResult(id, { tools: toolDefinitions() });
    }

    if (method === 'events/subscribe') {
      this.log('subscription requested', { event: params.name });
      if (params.name !== EVENT_NAME) {
        this.log('subscription rejected', { reason: 'invalid_event_name' });
        return rpcError(id, -32602, 'Invalid event name');
      }
      const args = params.arguments || {};
      const delivery = params.delivery || {};
      if (delivery.mode !== 'webhook' || typeof delivery.url !== 'string') {
        this.log('subscription rejected', { reason: 'webhook_delivery_required' });
        return rpcError(id, -32602, 'Webhook delivery required');
      }
      try { parseWhsec(delivery.secret); } catch {
        this.log('subscription rejected', { reason: 'invalid_signing_secret' });
        return rpcError(id, -32602, 'Invalid signing secret');
      }
      if (!this.skipVerification) {
        try { await validatePublicHttpsUrl(delivery.url); }
        catch (e) {
          this.log('subscription rejected', { reason: 'callback_url_invalid' });
          return rpcError(id, -32015, 'CallbackEndpointError', { reason: e.message });
        }
      }
      const subId = SubscriptionStore.idFor({ owner, url: delivery.url, name: params.name, arguments: args });
      if (!this.skipVerification) {
        const ok = await this.verifyCallback({ id: subId, url: delivery.url, secret: delivery.secret });
        this.log('callback verification completed', { subscriptionId: subId, verified: ok });
        if (!ok) return rpcError(id, -32015, 'CallbackEndpointError', { reason: 'challenge_failed' });
      }
      const requestedTtl = params.ttlMs === null ? null : Number(params.ttlMs || process.env.SUBSCRIPTION_TTL_MS || 86_400_000);
      const ttl = requestedTtl === null ? null : Math.max(60_000, Math.min(requestedTtl, 7 * 24 * 60 * 60 * 1000));
      const refreshBefore = ttl === null ? null : new Date(Date.now() + ttl).toISOString();
      this.subscriptions.upsert({
        id: subId, owner, name: params.name, arguments: args, url: delivery.url, secret: delivery.secret,
        active: true, createdAt: new Date().toISOString(), expiresAt: refreshBefore
      });
      this.log('subscription active', { subscriptionId: subId, refreshBefore });
      return rpcResult(id, { id: subId, refreshBefore, cursor: null, truncated: false });
    }

    if (method === 'events/unsubscribe') {
      const delivery = params.delivery || {};
      const removed = this.subscriptions.remove({ owner, name: params.name, arguments: params.arguments || {}, url: delivery.url });
      this.log('subscription removed', { event: params.name, removed });
      return rpcResult(id, {});
    }

    if (method === 'tools/call') {
      if (params.name === 'execute_event_action') {
        const a = params.arguments || {};
        if (!a.event_id || !a.action) return rpcError(id, -32602, 'event_id and action are required');
        this.log('event action requested', { eventId: a.event_id, action: a.action });
        if (a.action === 'AUTO_HANDLE' && !String(a.reply_text || '').trim()) {
          return rpcError(id, -32602, 'reply_text is required for AUTO_HANDLE');
        }
        const result = this.pending.resolve(a.event_id, a.action, a.note, a.reply_text);
        return rpcResult(id, { content: [{ type: 'text', text: JSON.stringify(result) }], structuredContent: result, isError: !result.ok });
      }
      if (params.name === 'get_event_status') {
        const rec = this.pending.get(params.arguments?.event_id);
        const result = rec ? { found: true, event: rec } : { found: false };
        return rpcResult(id, { content: [{ type: 'text', text: JSON.stringify(result) }], structuredContent: result });
      }
      return rpcError(id, -32601, 'Unknown tool');
    }

    return rpcError(id, -32601, `Method not found: ${method || '<missing>'}`);
  }

  async verifyCallback(subscription) {
    const challenge = randomId('verify');
    const msgId = randomId('msg_verification');
    const body = JSON.stringify({ type: 'verification', challenge });
    const ts = Math.floor(Date.now() / 1000);
    try {
      const response = await fetch(subscription.url, {
        method: 'POST', redirect: 'error', signal: AbortSignal.timeout(10_000),
        headers: {
          'content-type': 'application/json', 'webhook-id': msgId, 'webhook-timestamp': String(ts),
          'webhook-signature': signStandardWebhook(subscription.secret, msgId, ts, body),
          'X-MCP-Subscription-Id': subscription.id
        }, body
      });
      if (!response.ok) return false;
      const json = await response.json();
      const a = Buffer.from(String(json.challenge || ''));
      const b = Buffer.from(challenge);
      return a.length === b.length && crypto.timingSafeEqual(a, b);
    } catch { return false; }
  }

  async publish(owner, data) {
    const active = this.subscriptions.active(owner).filter(s => s.name === EVENT_NAME && matchesSubscription(s, data));
    const event = { eventId: data.event_id, name: EVENT_NAME, timestamp: new Date().toISOString(), data, cursor: null };
    const results = await Promise.allSettled(active.map(sub => this.deliver(sub, event)));
    const deliveriesAccepted = results.filter(r => r.status === 'fulfilled' && r.value.accepted).length;
    this.log('event delivery completed', {
      eventId: data.event_id,
      subscriptionsMatched: active.length,
      deliveriesAccepted
    });
    return { subscriptionsMatched: active.length, deliveriesAccepted };
  }

  async deliver(subscription, event) {
    const body = JSON.stringify(event);
    if (Buffer.byteLength(body, 'utf8') > 256 * 1024) throw new Error('event_payload_too_large');
    const ts = Math.floor(Date.now() / 1000);
    const response = await fetch(subscription.url, {
      method: 'POST', redirect: 'error', signal: AbortSignal.timeout(10_000),
      headers: {
        'content-type': 'application/json', 'webhook-id': event.eventId, 'webhook-timestamp': String(ts),
        'webhook-signature': signStandardWebhook(subscription.secret, event.eventId, ts, body),
        'X-MCP-Subscription-Id': subscription.id
      }, body
    });
    return { accepted: response.ok, status: response.status };
  }
}
