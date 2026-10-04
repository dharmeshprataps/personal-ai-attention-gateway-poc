import { randomId, nowIso } from './utils.mjs';

const ACTIONS = new Set(['INTERRUPT', 'DEFER', 'AUTO_HANDLE', 'DROP']);

export class PendingEvents {
  constructor() {
    this.events = new Map();
    // Transient source data is deliberately kept separately so normal status
    // responses and the on-disk subscription store never expose or persist it.
    this.context = new Map();
  }

  create({ channel, kind, deviceId, nativeRef, allowedActions = [...ACTIONS], ttlMs = 120_000, context }) {
    const eventId = randomId('evt');
    const rec = {
      eventId,
      channel,
      kind,
      deviceId,
      nativeRef,
      allowedActions: allowedActions.filter(a => ACTIONS.has(a)),
      createdAt: nowIso(),
      expiresAt: new Date(Date.now() + ttlMs).toISOString(),
      action: null,
      execution: null
    };
    this.events.set(eventId, rec);
    if (context) this.context.set(eventId, context);
    setTimeout(() => {
      this.events.delete(eventId);
      this.context.delete(eventId);
    }, ttlMs + 1_000).unref?.();
    return rec;
  }

  // Operational metadata only. User content (preview, actor, app text) is never persisted here.
  get(eventId) { return this.events.get(eventId); }

  undecidedWithContext() {
    return [...this.events.values()]
      .filter(event => !event.action && Date.parse(event.expiresAt) > Date.now())
      .map(event => ({ event, context: this.context.get(event.eventId) }))
      .filter(({ context }) => Boolean(context));
  }

  resolve(eventId, action, note, replyText) {
    const rec = this.events.get(eventId);
    if (!rec) return { ok: false, error: 'event_not_found_or_expired' };
    if (!ACTIONS.has(action) || !rec.allowedActions.includes(action)) return { ok: false, error: 'action_not_allowed' };
    if (rec.action) return { ok: true, idempotent: true, record: rec };
    rec.action = {
      action,
      note: note || undefined,
      ...(action === 'AUTO_HANDLE' && replyText ? { replyText: String(replyText).slice(0, 500) } : {}),
      decidedAt: nowIso()
    };
    return { ok: true, idempotent: false, record: rec };
  }

  acknowledgeExecution(eventId, { status, nativeAction, error }) {
    const rec = this.events.get(eventId);
    if (!rec) return { ok: false, error: 'event_not_found_or_expired' };
    if (!['EXECUTED', 'SKIPPED', 'FAILED'].includes(status)) return { ok: false, error: 'invalid_execution_status' };
    rec.execution = {
      status,
      ...(nativeAction ? { nativeAction } : {}),
      ...(error ? { error: String(error).slice(0, 300) } : {}),
      recordedAt: nowIso()
    };
    return { ok: true, record: rec };
  }
}
