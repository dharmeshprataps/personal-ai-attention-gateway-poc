import crypto from 'node:crypto';
import dns from 'node:dns/promises';
import net from 'node:net';

export const nowIso = () => new Date().toISOString();
export const randomId = (prefix) => `${prefix}_${crypto.randomBytes(12).toString('hex')}`;
export const sha256 = (value) => crypto.createHash('sha256').update(value).digest('hex');

export function canonicalJson(value) {
  if (Array.isArray(value)) return `[${value.map(canonicalJson).join(',')}]`;
  if (value && typeof value === 'object') {
    return `{${Object.keys(value).sort().map(k => `${JSON.stringify(k)}:${canonicalJson(value[k])}`).join(',')}}`;
  }
  return JSON.stringify(value);
}

export function parseWhsec(secret) {
  if (typeof secret !== 'string' || !secret.startsWith('whsec_')) throw new Error('invalid_signing_secret');
  const key = Buffer.from(secret.slice('whsec_'.length), 'base64');
  if (key.length < 24 || key.length > 64) throw new Error('invalid_signing_secret');
  return key;
}

export function signStandardWebhook(secret, msgId, timestampSeconds, body) {
  const key = parseWhsec(secret);
  const payload = `${msgId}.${timestampSeconds}.${body}`;
  const signature = crypto.createHmac('sha256', key).update(payload).digest('base64');
  return `v1,${signature}`;
}

function isPrivateIp(ip) {
  if (net.isIPv4(ip)) {
    const [a, b] = ip.split('.').map(Number);
    return a === 10 || a === 127 || a === 0 || (a === 169 && b === 254) || (a === 172 && b >= 16 && b <= 31) || (a === 192 && b === 168);
  }
  if (net.isIPv6(ip)) {
    const v = ip.toLowerCase();
    return v === '::1' || v === '::' || v.startsWith('fc') || v.startsWith('fd') || v.startsWith('fe80:');
  }
  return true;
}

export async function validatePublicHttpsUrl(rawUrl) {
  const url = new URL(rawUrl);
  if (url.protocol !== 'https:') throw new Error('callback_must_use_https');
  if (url.username || url.password) throw new Error('callback_credentials_not_allowed');
  if (url.hostname === 'localhost' || url.hostname.endsWith('.local')) throw new Error('callback_not_public');
  if (net.isIP(url.hostname) && isPrivateIp(url.hostname)) throw new Error('callback_not_public');
  const records = await dns.lookup(url.hostname, { all: true });
  if (!records.length || records.some(r => isPrivateIp(r.address))) throw new Error('callback_not_public');
  return url;
}

export async function readJson(req, limit = 256 * 1024) {
  const chunks = [];
  let size = 0;
  for await (const chunk of req) {
    size += chunk.length;
    if (size > limit) throw Object.assign(new Error('payload_too_large'), { statusCode: 413 });
    chunks.push(chunk);
  }
  const raw = Buffer.concat(chunks).toString('utf8');
  if (!raw) return {};
  try { return JSON.parse(raw); } catch { throw Object.assign(new Error('invalid_json'), { statusCode: 400 }); }
}

export function sendJson(res, status, body) {
  const raw = JSON.stringify(body);
  res.writeHead(status, { 'content-type': 'application/json; charset=utf-8', 'content-length': Buffer.byteLength(raw) });
  res.end(raw);
}
