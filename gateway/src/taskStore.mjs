import fs from 'node:fs';
import path from 'node:path';

/**
 * Durable local task ledger & usage tracker.
 * Stores task records as atomic JSON files + append-only usage JSONL so
 * disconnects and retries reconcile existing outcomes instead of silently duplicating actions.
 * Replies and tool activity are private, so everything is written owner-only.
 */
export class TaskStore {
  constructor(dataDir) {
    this.dataDir = dataDir;
    this.tasksDir = path.join(dataDir, 'tasks');
    this.usagePath = path.join(dataDir, 'usage.jsonl');
    fs.mkdirSync(this.tasksDir, { recursive: true, mode: 0o700 });
    // mkdir's mode is ignored for a directory that already exists.
    fs.chmodSync(this.tasksDir, 0o700);
    this.activeControllers = new Map();
    this.usageRecords = null;
  }

  _taskPath(taskId) {
    const safe = String(taskId).replace(/[^a-zA-Z0-9_-]/g, '_');
    return path.join(this.tasksDir, `${safe}.json`);
  }

  _readRecord(filePath) {
    try {
      const record = JSON.parse(fs.readFileSync(filePath, 'utf8'));
      return record && typeof record === 'object' && !Array.isArray(record) ? record : null;
    } catch {
      return null;
    }
  }

  _taskFiles() {
    const files = [];
    for (const name of fs.readdirSync(this.tasksDir)) {
      if (!name.endsWith('.json')) continue;
      const filePath = path.join(this.tasksDir, name);
      try {
        files.push({ filePath, mtimeMs: fs.statSync(filePath).mtimeMs });
      } catch {
        // Removed between readdir and stat
      }
    }
    return files;
  }

  getTask(taskId) {
    return this._readRecord(this._taskPath(taskId));
  }

  saveTask(record) {
    const p = this._taskPath(record.taskId);
    const tmp = `${p}.tmp`;
    fs.writeFileSync(tmp, JSON.stringify(record, null, 2), { encoding: 'utf8', mode: 0o600 });
    fs.renameSync(tmp, p);
    return record;
  }

  listTasks(limit = 50) {
    // Pick the newest files by mtime first, so a long history is never parsed in full on the event loop.
    const newest = this._taskFiles().sort((a, b) => b.mtimeMs - a.mtimeMs).slice(0, limit);
    const tasks = [];
    for (const { filePath } of newest) {
      const record = this._readRecord(filePath);
      if (record) tasks.push(record);
    }
    tasks.sort((a, b) => (b.updatedAt || 0) - (a.updatedAt || 0));
    return tasks;
  }

  /**
   * Marks 'running' records that no live request owns as failed, so a reply lost to a crash or
   * restart is reported instead of looking in-flight forever. Call it only once this process
   * owns the listening port: a second process that fails to bind must not touch live tasks.
   */
  failOrphanedRunning(reason = 'Mac gateway restarted before this reply finished. Send it again.') {
    let count = 0;
    for (const { filePath } of this._taskFiles()) {
      const record = this._readRecord(filePath);
      if (!record || record.status !== 'running' || !record.taskId || this.activeControllers.has(record.taskId)) continue;
      record.status = 'failed';
      record.error = reason;
      record.updatedAt = Date.now();
      try {
        this.saveTask(record);
        count += 1;
      } catch {
        // Leave this one; the next start retries
      }
    }
    return count;
  }

  /** Deletes task files not written for maxAgeMs. Returns how many were removed. */
  prune(maxAgeMs) {
    const cutoff = Date.now() - maxAgeMs;
    let count = 0;
    for (const { filePath, mtimeMs } of this._taskFiles()) {
      if (mtimeMs >= cutoff) continue;
      try {
        fs.unlinkSync(filePath);
        count += 1;
      } catch {
        // Already gone
      }
    }
    return count;
  }

  registerAbortController(taskId, controller) {
    this.activeControllers.set(taskId, controller);
  }

  clearAbortController(taskId) {
    this.activeControllers.delete(taskId);
  }

  cancelTask(taskId) {
    const controller = this.activeControllers.get(taskId);
    if (controller) {
      controller.abort();
      this.activeControllers.delete(taskId);
    }
    const existing = this.getTask(taskId);
    if (existing && existing.status === 'running') {
      existing.status = 'cancelled';
      existing.updatedAt = Date.now();
      this.saveTask(existing);
      return existing;
    }
    return existing;
  }

  _loadUsage() {
    if (this.usageRecords) return this.usageRecords;
    this.usageRecords = [];
    if (!fs.existsSync(this.usagePath)) return this.usageRecords;
    for (const line of fs.readFileSync(this.usagePath, 'utf8').split(/\r?\n/)) {
      if (!line) continue;
      try {
        this.usageRecords.push(JSON.parse(line));
      } catch {
        // Ignore malformed line
      }
    }
    return this.usageRecords;
  }

  recordUsage(entry) {
    const record = {
      timestamp: Date.now(),
      ...entry,
    };
    fs.appendFileSync(this.usagePath, `${JSON.stringify(record)}\n`, { encoding: 'utf8', mode: 0o600 });
    // Keep the parsed log in step, so summaries never reread the whole file.
    this.usageRecords?.push(record);
  }

  getUsageSummary(sinceMs = Date.now() - 30 * 24 * 60 * 60 * 1000) {
    const summary = {
      sinceMs,
      totalRequests: 0,
      inputTokens: 0,
      outputTokens: 0,
      byProvider: {},
      note: 'Token counts come from provider responses where reported; costs are not billing records.',
    };
    for (const rec of this._loadUsage()) {
      if (!rec || (rec.timestamp || 0) < sinceMs) continue;
      summary.totalRequests += 1;
      summary.inputTokens += rec.inputTokens || 0;
      summary.outputTokens += rec.outputTokens || 0;
      const p = rec.provider || 'unknown';
      if (!summary.byProvider[p]) {
        summary.byProvider[p] = { requests: 0, inputTokens: 0, outputTokens: 0 };
      }
      summary.byProvider[p].requests += 1;
      summary.byProvider[p].inputTokens += rec.inputTokens || 0;
      summary.byProvider[p].outputTokens += rec.outputTokens || 0;
    }
    return summary;
  }
}
