import test from 'node:test';
import assert from 'node:assert/strict';
import crypto from 'node:crypto';
import { mkdtemp, readFile, rm } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { PendingEvents } from '../src/pending.mjs';
import { matchesSubscription, SubscriptionStore } from '../src/subscriptions.mjs';
import { signStandardWebhook } from '../src/utils.mjs';
import { notificationAction } from '../src/adapters.mjs';
import { eventDefinition, toolDefinitions } from '../src/mcp.mjs';
import { OllamaDecider, PollingDecider } from '../src/ollama-decider.mjs';
import { NotificationTextLog } from '../src/notification-log.mjs';

test('notification text log appends capture and outcome records', async () => {
  const directory = await mkdtemp(join(tmpdir(), 'attention-log-'));
  const path = join(directory, 'notifications.txt');
  try {
    const log = new NotificationTextLog({ path });
    const captureId = await log.capture({
      packageName: 'com.whatsapp', senderName: 'Test Person', text: 'Private test text',
      supportsReply: true, policyContext: { attention_mode: 'BUSY', auto_reply_allowed: false }
    });
    await log.outcome(captureId, { action: 'DEFER', status: 'EXECUTED', detail: 'test' });
    const lines = (await readFile(path, 'utf8')).trim().split('\n').map(line => JSON.parse(line));
    assert.equal(lines.length, 2);
    assert.equal(lines[0].record_type, 'CAPTURED');
    assert.equal(lines[0].text, 'Private test text');
    assert.equal(lines[0].policy_context.auto_reply_allowed, false);
    assert.equal(lines[1].record_type, 'OUTCOME');
    assert.equal(lines[1].capture_id, captureId);
    assert.equal(lines[1].action, 'DEFER');
  } finally {
    await rm(directory, { recursive: true, force: true });
  }
});

test('pending store deliberately does not retain notification content', () => {
  const p = new PendingEvents();
  const rec = p.create({ channel: 'whatsapp', kind: 'message', deviceId: 'd1', nativeRef: 'notif-1' });
  assert.equal('preview' in rec, false);
  assert.equal('actor' in rec, false);
  assert.equal(rec.nativeRef, 'notif-1');
});

test('pending event context is available only to the local decision worker', () => {
  const p = new PendingEvents();
  const rec = p.create({
    channel: 'whatsapp', kind: 'message', deviceId: 'd1', nativeRef: 'notif-1',
    context: { preview: 'Private message' }
  });
  assert.equal('context' in p.get(rec.eventId), false);
  assert.equal(p.undecidedWithContext()[0].context.preview, 'Private message');
});

test('Ollama decider accepts only an action advertised by the event', async () => {
  let request;
  const decider = new OllamaDecider({
    model: 'test-model',
    fetchImpl: async (_url, init) => {
      request = JSON.parse(init.body);
      return new Response(JSON.stringify({ message: { content: '{"action":"DEFER","reason":"not urgent"}' } }), { status: 200 });
    }
  });
  const result = await decider.decide({
    event: { channel: 'notification', kind: 'message', deviceId: 'd1', allowedActions: ['INTERRUPT', 'DEFER', 'DROP'] },
    context: { preview: 'FYI' }
  });
  assert.equal(result.action, 'DEFER');
  assert.deepEqual(request.format.properties.action.enum, ['INTERRUPT', 'DEFER', 'DROP']);
});

test('Ollama decider requires reply text for AUTO_HANDLE', async () => {
  const decider = new OllamaDecider({
    model: 'test-model',
    fetchImpl: async () => new Response(JSON.stringify({
      message: { content: '{"action":"AUTO_HANDLE","reason":"safe reply","reply_text":"Got it"}' }
    }), { status: 200 })
  });
  const result = await decider.decide({
    event: { channel: 'whatsapp', kind: 'message', deviceId: 'd1', allowedActions: ['INTERRUPT', 'AUTO_HANDLE'] },
    context: { preview: 'POC REPLY: acknowledge this', supports_reply: true }
  });
  assert.equal(result.action, 'AUTO_HANDLE');
  assert.equal(result.replyText, 'Got it');
});

test('semantic urgency score escalates a cautious model decision', async () => {
  const decider = new OllamaDecider({
    model: 'test-model',
    fetchImpl: async () => new Response(JSON.stringify({
      message: { content: '{"action":"DEFER","reason":"medical help may be needed","urgency":92,"importance":90,"confidence":88}' }
    }), { status: 200 })
  });
  const result = await decider.decide({
    event: { channel: 'whatsapp', kind: 'message', deviceId: 'd1', allowedActions: ['INTERRUPT', 'DEFER'] },
    context: { preview: 'I fell and cannot get up', policy_context: { attention_mode: 'SLEEPING' } }
  });
  assert.equal(result.action, 'INTERRUPT');
  assert.match(result.auditNote, /u=92,i=90,c=88/);
});

test('non-urgent personal message uses the exact configured reply', async () => {
  const decider = new OllamaDecider({
    model: 'test-model',
    fetchImpl: async () => new Response(JSON.stringify({
      message: { content: '{"action":"DEFER","reason":"friendly non-urgent update","urgency":8,"importance":25,"confidence":91}' }
    }), { status: 200 })
  });
  const result = await decider.decide({
    event: { channel: 'whatsapp', kind: 'message', deviceId: 'd1', allowedActions: ['INTERRUPT', 'DEFER', 'AUTO_HANDLE'] },
    context: { preview: 'Want to catch up later?', policy_context: { auto_reply_allowed: true, auto_reply_text: 'My exact reply' } }
  });
  assert.equal(result.action, 'AUTO_HANDLE');
  assert.equal(result.replyText, 'My exact reply');
});

test('polling decider records a bounded local decision', async () => {
  const p = new PendingEvents();
  const rec = p.create({ channel: 'notification', kind: 'message', deviceId: 'd1', context: { preview: 'FYI' } });
  const logs = [];
  const worker = new PollingDecider({
    pending: p,
    decider: { decide: async () => ({ action: 'DEFER', reason: 'not urgent' }) },
    log: message => logs.push(message)
  });
  await worker.runOnce();
  assert.equal(p.get(rec.eventId).action.action, 'DEFER');
  assert.match(logs[0], /^\[local-decider\] poll .* pending=1$/);
  assert.match(logs[1], /action="DEFER"/);
});

test('polling decider logs an empty heartbeat', async () => {
  const logs = [];
  const worker = new PollingDecider({
    pending: new PendingEvents(),
    decider: { decide: async () => assert.fail('no event should be decided') },
    log: message => logs.push(message)
  });
  await worker.runOnce();
  assert.match(logs[0], /^\[local-decider\] poll .* pending=0$/);
});

test('action resolution is bounded and idempotent', () => {
  const p = new PendingEvents();
  const rec = p.create({ channel: 'slack', kind: 'mention', deviceId: 'd1', allowedActions: ['INTERRUPT', 'DEFER', 'DROP'] });
  assert.equal(p.resolve(rec.eventId, 'DROP').ok, true);
  const second = p.resolve(rec.eventId, 'INTERRUPT');
  assert.equal(second.ok, true);
  assert.equal(second.idempotent, true);
  assert.equal(p.get(rec.eventId).action.action, 'DROP');
  const notAllowed = p.resolve(rec.eventId, 'AUTO_HANDLE');
  assert.equal(notAllowed.ok, false);
  assert.equal(notAllowed.error, 'action_not_allowed');
});

test('execution acknowledgement records only operational result', () => {
  const p = new PendingEvents();
  const rec = p.create({ channel: 'notification', kind: 'alert', deviceId: 'd1' });
  const out = p.acknowledgeExecution(rec.eventId, { status: 'EXECUTED', nativeAction: 'DISMISS' });
  assert.equal(out.ok, true);
  assert.equal(p.get(rec.eventId).execution.nativeAction, 'DISMISS');
});

test('subscription filters match channel, kind and device', () => {
  const sub = { arguments: { channel: 'whatsapp', kind: 'message', device_id: 'd1' } };
  assert.equal(matchesSubscription(sub, { channel: 'whatsapp', kind: 'message', device_id: 'd1' }), true);
  assert.equal(matchesSubscription(sub, { channel: 'slack', kind: 'message', device_id: 'd1' }), false);
});

test('subscription id is deterministic', () => {
  const a = SubscriptionStore.idFor({ owner: 'u', url: 'https://x.example/cb', name: 'attention.requested', arguments: { channel: 'slack', kind: 'mention' } });
  const b = SubscriptionStore.idFor({ owner: 'u', url: 'https://x.example/cb', name: 'attention.requested', arguments: { kind: 'mention', channel: 'slack' } });
  assert.equal(a, b);
});

test('standard webhook signature matches HMAC-SHA256 construction', () => {
  const key = crypto.randomBytes(32);
  const secret = `whsec_${key.toString('base64')}`;
  const body = '{"hello":"world"}';
  const expected = `v1,${crypto.createHmac('sha256', key).update(`msg_1.123.${body}`).digest('base64')}`;
  assert.equal(signStandardWebhook(secret, 'msg_1', 123, body), expected);
});

test('notification adapter maps bounded AI attention actions', () => {
  assert.equal(notificationAction('DROP').nativeAction, 'DISMISS');
  assert.equal(notificationAction('DEFER').nativeAction, 'DISMISS_FOR_NOW');
  assert.equal(notificationAction('INTERRUPT').nativeAction, 'LEAVE_VISIBLE');
  assert.equal(notificationAction('AUTO_HANDLE').nativeAction, 'DIRECT_REPLY');
});

test('MCP surface is asynchronous attention + bounded execution tools', () => {
  assert.equal(eventDefinition().name, 'attention.requested');
  const names = toolDefinitions().map(t => t.name);
  assert.deepEqual(names, ['execute_event_action', 'get_event_status']);
  assert.equal(names.includes('publish_interruption_context'), false);
});
