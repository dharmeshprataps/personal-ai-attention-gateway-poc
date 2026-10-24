import http from 'node:http';
import { appendFile, mkdir } from 'node:fs/promises';
import path from 'node:path';
import { PendingEvents } from './pending.mjs';
import { McpGateway } from './mcp.mjs';
import { PollingDecider } from './ollama-decider.mjs';
import { notificationAction } from './adapters.mjs';
import { NotificationTextLog } from './notification-log.mjs';
import { readJson, sendJson } from './utils.mjs';

const pending = new PendingEvents();
const mcp = new McpGateway({ pending });
const localDecider = new PollingDecider({ pending });
const notificationLog = new NotificationTextLog();
const port = Number(process.env.PORT || 8787);
const apiToken = process.env.API_TOKEN?.trim();
const mcpPathSecret = process.env.MCP_PATH_SECRET?.trim();
const instagramSubmitSecret = process.env.INSTAGRAM_SUBMIT_SECRET?.trim();
const instagramQueuePath = process.env.INSTAGRAM_QUEUE_PATH || 'data/instagram-link-inbox.txt';

function sendHtml(res, status, body) {
  res.writeHead(status, {
    'content-type': 'text/html; charset=utf-8',
    'cache-control': 'no-store',
    'x-robots-tag': 'noindex, nofollow'
  });
  res.end(body);
}

function isInstagramMediaUrl(value) {
  try {
    const url = new URL(value);
    return (url.hostname === 'instagram.com' || url.hostname === 'www.instagram.com')
      && /^\/(?:p|reel)\/[A-Za-z0-9_-]+/.test(url.pathname);
  } catch {
    return false;
  }
}

function linkSubmitPage(action, message = '') {
  const notice = message ? `<p class="notice">${message}</p>` : '';
  return `<!doctype html><html lang="en"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>Instagram media queue</title><style>body{margin:0;background:#111827;color:#f9fafb;font:16px system-ui,sans-serif}.wrap{max-width:640px;margin:10vh auto;padding:32px}h1{font-size:28px}p{color:#cbd5e1;line-height:1.5}textarea{box-sizing:border-box;width:100%;min-height:180px;padding:14px;border:1px solid #475569;border-radius:10px;background:#0f172a;color:#fff;font:14px ui-monospace,monospace}button{margin-top:14px;padding:12px 18px;border:0;border-radius:9px;background:#22c55e;color:#052e16;font-weight:700;cursor:pointer}.notice{padding:12px;border-radius:8px;background:#14532d;color:#dcfce7}</style><main class="wrap"><h1>Instagram media queue</h1><p>Paste one public Reel or post link per line. Your Mac downloads the media and extracts video frames automatically.</p>${notice}<form method="post" action="${action}"><textarea name="links" required placeholder="https://www.instagram.com/reel/…"></textarea><br><button type="submit">Add to queue</button></form></main></html>`;
}

async function readForm(req) {
  let raw = '';
  for await (const chunk of req) {
    raw += chunk;
    if (raw.length > 20_000) throw new Error('Form is too large');
  }
  return new URLSearchParams(raw);
}

function boundedPolicyContext(value) {
  if (!value || typeof value !== 'object' || Array.isArray(value)) return undefined;
  return {
    attention_mode: String(value.attention_mode || 'BUSY').slice(0, 30),
    sender_rule: String(value.sender_rule || 'ASK_URGENCY').slice(0, 40),
    app_rule: String(value.app_rule || 'ASK_URGENCY').slice(0, 40),
    is_group: value.is_group === true,
    repeat_count_5m: Math.max(0, Math.min(99, Number(value.repeat_count_5m) || 0)),
    auto_reply_allowed: value.auto_reply_allowed === true,
    auto_reply_text: String(value.auto_reply_text || '').slice(0, 500),
    instruction: 'Score semantic urgency, importance, and confidence. Interrupt urgent or high-impact items. Otherwise use AUTO_HANDLE only when auto_reply_allowed is true, using auto_reply_text exactly; otherwise DEFER.'
  };
}

function apiPrincipal(req) {
  const auth = req.headers.authorization || '';
  if (!apiToken) return 'user:poc';
  if (auth === `Bearer ${apiToken}`) return 'user:poc';
  return null;
}

// POC auth for ChatGPT developer mode: the MCP URL itself contains a long random
// capability secret. This avoids building OAuth just to prove the end-to-end loop.
// Do not use this pattern for production.
function isMcpPath(pathname) {
  if (mcpPathSecret) return pathname === `/mcp/${encodeURIComponent(mcpPathSecret)}` || pathname === `/mcp/${mcpPathSecret}`;
  return pathname === '/mcp';
}

function transientPayload(rec, input) {
  return {
    event_id: rec.eventId,
    channel: rec.channel,
    kind: rec.kind,
    device_id: rec.deviceId,
    ...(input.actor ? { actor: input.actor } : {}),
    ...(input.preview ? { preview: String(input.preview).slice(0, 2000) } : {}),
    ...(input.source_app ? { source_app: String(input.source_app).slice(0, 200) } : {}),
    ...(input.thread_id ? { thread_id: String(input.thread_id).slice(0, 300) } : {}),
    ...(input.requested_action ? { requested_action: input.requested_action } : {}),
    ...(input.policy_context ? { policy_context: input.policy_context } : {}),
    allowed_actions: rec.allowedActions,
    deadline_at: rec.expiresAt
  };
}

async function ingest(owner, input) {
  const rec = pending.create({
    channel: input.channel,
    kind: input.kind,
    deviceId: input.device_id || 'unknown-device',
    nativeRef: input.native_ref,
    allowedActions: input.allowed_actions,
    ttlMs: input.ttl_ms || 300_000,
    context: {
      ...(input.actor ? { actor: input.actor } : {}),
      ...(input.preview ? { preview: String(input.preview).slice(0, 2000) } : {}),
      ...(input.source_app ? { source_app: String(input.source_app).slice(0, 200) } : {}),
      ...(input.thread_id ? { thread_id: String(input.thread_id).slice(0, 300) } : {}),
      ...(input.supports_reply ? { supports_reply: true } : {}),
      ...(input.policy_context ? { policy_context: input.policy_context } : {})
    }
  });
  const payload = transientPayload(rec, input);
  const delivery = localDecider.decider.enabled()
    ? { skipped: 'local_decider_enabled', subscriptionsMatched: 0, deliveriesAccepted: 0 }
    : await mcp.publish(owner, payload).catch(() => ({ subscriptionsMatched: 0, deliveriesAccepted: 0 }));
  return { rec, delivery };
}

function eventIdFromPath(pathname, suffix = '') {
  const parts = pathname.split('/').filter(Boolean);
  if (suffix && parts.at(-1) === suffix) return decodeURIComponent(parts.at(-2));
  return decodeURIComponent(parts.at(-1));
}

const server = http.createServer(async (req, res) => {
  try {
    const url = new URL(req.url, `http://${req.headers.host || 'localhost'}`);

    const submitPath = instagramSubmitSecret ? `/instagram/${encodeURIComponent(instagramSubmitSecret)}` : '';
    if (req.method === 'GET' && url.pathname === '/') {
      return sendHtml(res, 200, '<!doctype html><html lang="en"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>Dharmesh Pratap</title><style>body{margin:0;display:grid;min-height:100vh;place-items:center;background:#111827;color:#f8fafc;font:16px system-ui,sans-serif}main{max-width:560px;padding:36px;text-align:center}h1{font-size:42px;margin:0 0 12px}p{color:#cbd5e1;line-height:1.6}</style><main><h1>Dharmesh Pratap</h1><p>This private media-processing service is online.</p></main></html>');
    }
    if (submitPath && url.pathname === submitPath && req.method === 'GET') {
      return sendHtml(res, 200, linkSubmitPage(submitPath));
    }
    if (submitPath && url.pathname === submitPath && req.method === 'POST') {
      const form = await readForm(req);
      const links = String(form.get('links') || '').split(/\s+/).filter(isInstagramMediaUrl);
      if (!links.length) return sendHtml(res, 400, linkSubmitPage(submitPath, 'Add at least one valid public Instagram Reel or post URL.'));
      await mkdir(path.dirname(instagramQueuePath), { recursive: true });
      await appendFile(instagramQueuePath, `${links.join('\n')}\n`, { encoding: 'utf8', mode: 0o600 });
      return sendHtml(res, 200, linkSubmitPage(submitPath, `${links.length} link${links.length === 1 ? '' : 's'} added to the queue.`));
    }

    if (req.method === 'GET' && url.pathname === '/health') {
      return sendJson(res, 200, {
        ok: true,
        service: 'personal-ai-attention-gateway',
        version: '1.1.0-poc',
        mcpPathConfigured: Boolean(mcpPathSecret)
      });
    }

    // ChatGPT MCP traffic is authenticated for the POC by an unguessable URL path.
    // The path is never returned by the server.
    if (req.method === 'POST' && isMcpPath(url.pathname)) {
      const body = await readJson(req);
      const response = await mcp.handle(body, 'user:poc');
      return sendJson(res, 200, response);
    }

    // Every device/API endpoint remains bearer-token protected even during the POC.
    const owner = apiPrincipal(req);
    if (!owner) return sendJson(res, 401, { error: 'Unauthorized' });

    if (req.method === 'GET' && url.pathname === '/v1/poc/status') {
      return sendJson(res, 200, {
        ok: true,
        activeSubscriptions: mcp.subscriptions.active(owner).length,
        notificationLogPath: notificationLog.path,
        note: 'POC status intentionally exposes operational metadata only.'
      });
    }

    if (req.method === 'POST' && url.pathname === '/v1/events/ingest') {
      const input = await readJson(req);
      if (!input.channel || !input.kind) return sendJson(res, 400, { error: 'channel and kind are required' });
      const out = await ingest(owner, input);
      return sendJson(res, 202, { eventId: out.rec.eventId, delivery: out.delivery, expiresAt: out.rec.expiresAt });
    }

    if (req.method === 'POST' && url.pathname === '/v1/adapters/android/capture') {
      const input = await readJson(req);
      if (!input.packageName) return sendJson(res, 400, { error: 'packageName is required' });
      const captureId = await notificationLog.capture(input);
      return sendJson(res, 202, { ok: true, captureId });
    }

    if (req.method === 'POST' && /^\/v1\/adapters\/android\/capture\/[^/]+\/outcome$/.test(url.pathname)) {
      const parts = url.pathname.split('/').filter(Boolean);
      const captureId = decodeURIComponent(parts.at(-2));
      const input = await readJson(req);
      await notificationLog.outcome(captureId, input);
      return sendJson(res, 202, { ok: true, captureId });
    }

    if (req.method === 'GET' && /^\/v1\/events\/[^/]+$/.test(url.pathname)) {
      const eventId = eventIdFromPath(url.pathname);
      const rec = pending.get(eventId);
      return sendJson(res, rec ? 200 : 404, rec ? rec : { error: 'Not found' });
    }

    if (req.method === 'POST' && /^\/v1\/events\/[^/]+\/execution$/.test(url.pathname)) {
      const eventId = eventIdFromPath(url.pathname, 'execution');
      const body = await readJson(req);
      const result = pending.acknowledgeExecution(eventId, body);
      return sendJson(res, result.ok ? 200 : 400, result);
    }

    if (req.method === 'POST' && url.pathname === '/v1/adapters/android/notification') {
      const input = await readJson(req);
      if (!input.notificationKey || !input.packageName) {
        return sendJson(res, 400, { error: 'notificationKey and packageName are required' });
      }
      const policyContext = boundedPolicyContext(input.policyContext);
      const autoReplyAllowed = input.supportsReply === true && policyContext?.auto_reply_allowed === true;
      const out = await ingest(owner, {
        channel: input.channel || 'notification',
        kind: input.kind || 'notification',
        source_app: input.packageName,
        device_id: input.deviceId || 'android-primary',
        native_ref: input.notificationKey,
        actor: input.senderName ? { display_name: input.senderName } : undefined,
        preview: input.text ? String(input.text).slice(0, 2000) : undefined,
        thread_id: input.conversationId,
        requested_action: 'surface_attention',
        allowed_actions: autoReplyAllowed
          ? ['INTERRUPT', 'DEFER', 'AUTO_HANDLE', 'DROP']
          : ['INTERRUPT', 'DEFER', 'DROP'],
        supports_reply: autoReplyAllowed,
        policy_context: policyContext,
        ttl_ms: Number(process.env.NOTIFICATION_EVENT_TTL_MS || 300_000)
      });
      return sendJson(res, 202, { eventId: out.rec.eventId, delivery: out.delivery, expiresAt: out.rec.expiresAt });
    }

    if (req.method === 'GET' && /^\/v1\/adapters\/android\/notification\/[^/]+\/action$/.test(url.pathname)) {
      const parts = url.pathname.split('/').filter(Boolean);
      const eventId = decodeURIComponent(parts.at(-2));
      const rec = pending.get(eventId);
      if (!rec) return sendJson(res, 404, { error: 'Not found or expired' });
      if (!rec.action) return sendJson(res, 200, { eventId, decided: false });
      return sendJson(res, 200, {
        eventId,
        decided: true,
        action: rec.action,
        adapterAction: notificationAction(rec.action.action)
      });
    }

    sendJson(res, 404, { error: 'Not found' });
  } catch (error) {
    sendJson(res, error.statusCode || 500, { error: error.message || 'Internal error' });
  }
});

server.listen(port, '0.0.0.0', () => {
  console.log(`personal-ai-attention-gateway POC listening on 0.0.0.0:${port}`);
  localDecider.start();
});
