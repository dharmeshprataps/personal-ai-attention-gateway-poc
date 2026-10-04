import { appendFile, mkdir } from 'node:fs/promises';
import { dirname, resolve } from 'node:path';
import { randomId, nowIso } from './utils.mjs';

export class NotificationTextLog {
  constructor({ path = process.env.NOTIFICATION_LOG_PATH || 'data/notifications.txt' } = {}) {
    this.path = resolve(path);
    this.queue = Promise.resolve();
  }

  async capture(input) {
    const captureId = randomId('cap');
    await this.append({
      record_type: 'CAPTURED',
      recorded_at: nowIso(),
      capture_id: captureId,
      device_id: String(input.deviceId || 'android-primary').slice(0, 100),
      package_name: String(input.packageName || '').slice(0, 300),
      channel: String(input.channel || 'notification').slice(0, 100),
      kind: String(input.kind || 'notification').slice(0, 100),
      sender_name: String(input.senderName || '').slice(0, 300),
      text: String(input.text || '').slice(0, 4000),
      conversation_id: String(input.conversationId || '').slice(0, 300),
      supports_reply: input.supportsReply === true,
      policy_context: boundedPolicyContext(input.policyContext)
    });
    return captureId;
  }

  async outcome(captureId, input) {
    await this.append({
      record_type: 'OUTCOME',
      recorded_at: nowIso(),
      capture_id: String(captureId).slice(0, 200),
      action: String(input.action || '').slice(0, 50),
      status: String(input.status || '').slice(0, 50),
      detail: String(input.detail || '').slice(0, 300),
      event_id: String(input.eventId || '').slice(0, 200)
    });
  }

  append(record) {
    const line = `${JSON.stringify(record)}\n`;
    this.queue = this.queue.then(async () => {
      await mkdir(dirname(this.path), { recursive: true });
      await appendFile(this.path, line, { encoding: 'utf8', mode: 0o600 });
    });
    return this.queue;
  }
}

function boundedPolicyContext(value) {
  if (!value || typeof value !== 'object' || Array.isArray(value)) return undefined;
  return {
    attention_mode: String(value.attention_mode || '').slice(0, 30),
    sender_rule: String(value.sender_rule || '').slice(0, 40),
    app_rule: String(value.app_rule || '').slice(0, 40),
    is_group: value.is_group === true,
    repeat_count_5m: Math.max(0, Math.min(99, Number(value.repeat_count_5m) || 0)),
    auto_reply_allowed: value.auto_reply_allowed === true
  };
}
