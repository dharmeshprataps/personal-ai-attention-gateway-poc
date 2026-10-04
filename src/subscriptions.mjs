import fs from 'node:fs';
import path from 'node:path';
import { canonicalJson, sha256 } from './utils.mjs';

export class SubscriptionStore {
  constructor(file = process.env.SUBSCRIPTION_FILE || './data/subscriptions.json') {
    this.file = path.resolve(file);
    this.state = this.#load();
  }
  #load() {
    try { return JSON.parse(fs.readFileSync(this.file, 'utf8')); }
    catch { return { subscriptions: [] }; }
  }
  #save() {
    fs.mkdirSync(path.dirname(this.file), { recursive: true });
    fs.writeFileSync(this.file, JSON.stringify(this.state, null, 2));
  }
  static idFor({ owner, url, name, arguments: args = {} }) {
    return `sub_${sha256(`${owner}|${url}|${name}|${canonicalJson(args)}`).slice(0, 24)}`;
  }
  upsert(subscription) {
    const index = this.state.subscriptions.findIndex(s => s.id === subscription.id);
    if (index >= 0) this.state.subscriptions[index] = subscription;
    else this.state.subscriptions.push(subscription);
    this.#save();
    return subscription;
  }
  remove({ owner, name, arguments: args = {}, url }) {
    const id = SubscriptionStore.idFor({ owner, name, arguments: args, url });
    const before = this.state.subscriptions.length;
    this.state.subscriptions = this.state.subscriptions.filter(s => s.id !== id);
    if (this.state.subscriptions.length !== before) this.#save();
    return before !== this.state.subscriptions.length;
  }
  active(owner, now = Date.now()) {
    return this.state.subscriptions.filter(s => s.owner === owner && s.active && (!s.expiresAt || Date.parse(s.expiresAt) > now));
  }
}

export function matchesSubscription(subscription, payload) {
  const a = subscription.arguments || {};
  if (a.channel && a.channel !== payload.channel) return false;
  if (a.kind && a.kind !== payload.kind) return false;
  if (a.device_id && a.device_id !== payload.device_id) return false;
  return true;
}
