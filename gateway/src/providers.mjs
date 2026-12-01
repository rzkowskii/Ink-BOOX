import { setTimeout as delay } from 'node:timers/promises';
import { executeTool, getToolDefinitions } from './tools.mjs';
import { redactSecrets } from './auth.mjs';

const DEFAULT_MODELS = {
  anthropic: 'claude-sonnet-5-5',
  openai: 'gpt-4.1',
  deepseek: 'deepseek-chat',
  qwen: 'qwen-plus',
  gemini: 'gemini-2.5-flash',
  local: 'local-model',
  ollama: 'qwen2.5:14b',
};
const MODEL_ENV = {
  anthropic: 'ANTHROPIC_MODEL',
  openai: 'OPENAI_MODEL',
  deepseek: 'DEEPSEEK_MODEL',
  qwen: 'QWEN_MODEL',
  gemini: 'GEMINI_MODEL',
  local: 'LOCAL_OPENAI_MODEL',
  ollama: 'OLLAMA_MODEL',
};
const MAX_TOOL_ROUNDS = 5;
// Accepted by every current Claude model; raise with ANTHROPIC_MAX_TOKENS for long thinking.
const ANTHROPIC_MAX_TOKENS = 32000;
const ANTHROPIC_EFFORTS = ['low', 'medium', 'high', 'xhigh', 'max'];
const HTTP_HINTS = {
  401: 'API key rejected',
  403: 'access denied',
  404: 'model or endpoint not found',
  429: 'rate limited',
  503: 'provider overloaded',
  529: 'provider overloaded',
};

function modelFor(provider, env) {
  return env[MODEL_ENV[provider]] || DEFAULT_MODELS[provider];
}

// Base URLs come from the gateway's own configuration only, never from a request.
function baseUrl(env, key, fallback) {
  return (env[key] || fallback).replace(/\/+$/, '');
}

export function listConfiguredProviders(env = process.env) {
  return {
    anthropic: { configured: Boolean(env.ANTHROPIC_API_KEY), model: modelFor('anthropic', env), supportsVision: true, supportsImageGen: false, supportsTools: true },
    openai: { configured: Boolean(env.OPENAI_API_KEY), model: modelFor('openai', env), supportsVision: true, supportsImageGen: true, supportsTools: true },
    deepseek: { configured: Boolean(env.DEEPSEEK_API_KEY), model: modelFor('deepseek', env), supportsVision: false, supportsImageGen: false, supportsTools: true },
    qwen: { configured: Boolean(env.QWEN_API_KEY), model: modelFor('qwen', env), supportsVision: true, supportsImageGen: false, supportsTools: true },
    gemini: { configured: Boolean(env.GEMINI_API_KEY), model: modelFor('gemini', env), supportsVision: true, supportsImageGen: false, supportsTools: false },
    local: { configured: Boolean(env.LOCAL_OPENAI_BASE_URL), model: modelFor('local', env), supportsVision: true, supportsImageGen: false, supportsTools: true },
    ollama: { configured: Boolean(env.OLLAMA_BASE_URL), model: modelFor('ollama', env), supportsVision: false, supportsImageGen: false, supportsTools: false },
  };
}

/**
 * Picks a provider when the request did not name one. A named provider that is not
 * configured must be refused by the caller, never replaced through this chain.
 */
export function resolveProvider(requested, env = process.env) {
  const providers = listConfiguredProviders(env);
  if (requested && providers[requested]?.configured) return requested;
  const def = env.INK_DEFAULT_PROVIDER || 'anthropic';
  if (providers[def]?.configured) return def;
  for (const [name, info] of Object.entries(providers)) {
    if (info.configured) return name;
  }
  return null;
}

function errorText(error) {
  const text = typeof error === 'string' ? error : error?.message || JSON.stringify(error);
  return String(text).slice(0, 200);
}

/**
 * POSTs JSON to a provider and returns the successful response. Failures become one short
 * sentence the tablet can show; a busy provider is retried once, since nothing has streamed yet.
 */
async function providerFetch(label, url, headers, body, signal) {
  for (let attempt = 0; ; attempt++) {
    let res;
    try {
      res = await fetch(url, { method: 'POST', headers, body: JSON.stringify(body), signal });
    } catch (err) {
      if (signal?.aborted) throw err;
      throw new Error(`${label} is unreachable at ${new URL(url).host} (${err.cause?.code || err.cause?.message || err.message})`);
    }
    if (res.ok) return res;
    const raw = await res.text();
    if (attempt === 0 && [429, 503, 529].includes(res.status)) {
      await delay(1500, undefined, { signal });
      continue;
    }
    let detail = raw;
    try {
      const parsed = JSON.parse(raw);
      detail = errorText(parsed.error ?? parsed.message ?? parsed);
    } catch {
      // Not JSON: show the start of the body as it is
    }
    const hint = HTTP_HINTS[res.status];
    const error = new Error(`${label} HTTP ${res.status}${hint ? ` (${hint})` : ''}: ${detail.slice(0, 200)}`);
    error.status = res.status;
    throw error;
  }
}

/** Yields the trimmed, non-empty lines of a streamed body, including an unterminated last line. */
async function* streamLines(res) {
  const decoder = new TextDecoder();
  let buf = '';
  for await (const chunk of res.body) {
    buf += decoder.decode(chunk, { stream: true });
    const lines = buf.split('\n');
    buf = lines.pop();
    for (const line of lines) {
      if (line.trim()) yield line.trim();
    }
  }
  if (buf.trim()) yield buf.trim();
}

/** Yields the JSON payload of each SSE data line. */
async function* sseJson(res) {
  for await (const line of streamLines(res)) {
    if (!line.startsWith('data:')) continue;
    const payload = line.slice(5).trim();
    if (payload === '[DONE]') continue;
    try {
      yield JSON.parse(payload);
    } catch {
      // Keep-alive or a non-JSON data line
    }
  }
}

function requireReply(provider, text, reason) {
  if (!text.trim()) throw new Error(`${provider} returned an empty reply${reason ? ` (${reason})` : ''}`);
}

/**
 * Runs one tool call and reports it. args === null means the model's arguments were not
 * valid JSON; such a call is answered with an error and never executed.
 */
async function runTool(name, args, config, signal, onEvent, toolLog) {
  signal?.throwIfAborted();
  onEvent({ type: 'tool_start', tool: name, args: args ?? {} });
  let result;
  let failed = false;
  try {
    if (args === null) throw new Error('Tool arguments were not valid JSON, so the call was not run.');
    result = await executeTool(name, args, config, signal);
  } catch (err) {
    result = { error: err.message };
    failed = true;
  }
  // A tool that echoes a configured key must not pass it to the model, the tablet or the log.
  const content = redactSecrets(JSON.stringify(result), config.env);
  const summary = content.slice(0, 300);
  // The log keeps a summary only: full tool output (file contents, script output) is not persisted.
  toolLog.push({ tool: name, args: args ?? {}, summary });
  onEvent({ type: 'tool_result', tool: name, summary });
  return { content, failed };
}

export async function runProviderChat({ provider, messages, systemPrompt, images = [], enableTools = true, config, signal, onEvent }) {
  const env = config.env;
  if (images.length > 0 && listConfiguredProviders(env)[provider]?.supportsVision === false) {
    // Shown by the tablet as tool activity, so a dropped photo or sketch is never silent.
    onEvent({ type: 'tool_result', tool: 'notice', summary: `${provider} cannot read images, so the attachment was not sent.` });
  }
  if (provider === 'openai') {
    return runOpenAiCompatible({
      endpointUrl: `${baseUrl(env, 'OPENAI_BASE_URL', 'https://api.openai.com/v1')}/chat/completions`,
      apiKey: env.OPENAI_API_KEY,
      providerName: 'openai',
      messages, systemPrompt, images, enableTools, config, signal, onEvent,
    });
  }
  if (provider === 'deepseek') {
    return runOpenAiCompatible({
      endpointUrl: `${baseUrl(env, 'DEEPSEEK_BASE_URL', 'https://api.deepseek.com')}/chat/completions`,
      apiKey: env.DEEPSEEK_API_KEY,
      providerName: 'deepseek',
      messages, systemPrompt, images: [], enableTools, config, signal, onEvent,
    });
  }
  if (provider === 'qwen') {
    return runOpenAiCompatible({
      endpointUrl: `${baseUrl(env, 'QWEN_BASE_URL', 'https://dashscope-intl.aliyuncs.com/compatible-mode/v1')}/chat/completions`,
      apiKey: env.QWEN_API_KEY,
      providerName: 'qwen',
      messages, systemPrompt, images, enableTools, config, signal, onEvent,
    });
  }
  if (provider === 'local') {
    return runOpenAiCompatible({
      endpointUrl: `${baseUrl(env, 'LOCAL_OPENAI_BASE_URL', 'http://localhost:1234/v1')}/chat/completions`,
      apiKey: env.LOCAL_OPENAI_API_KEY || '',
      providerName: 'local',
      messages, systemPrompt, images, enableTools, config, signal, onEvent,
    });
  }
  if (provider === 'anthropic') return runAnthropic({ messages, systemPrompt, images, enableTools, config, signal, onEvent });
  if (provider === 'gemini') return runGemini({ messages, systemPrompt, images, config, signal, onEvent });
  if (provider === 'ollama') return runOllama({ messages, systemPrompt, config, signal, onEvent });
  throw new Error(`Unsupported or unconfigured provider: ${provider}`);
}

async function runOpenAiCompatible({ endpointUrl, apiKey, providerName, messages, systemPrompt, images, enableTools, config, signal, onEvent }) {
  const model = modelFor(providerName, config.env);
  const apiMessages = [];
  if (systemPrompt) apiMessages.push({ role: 'system', content: systemPrompt });
  messages.forEach((m, idx) => {
    if (idx === messages.length - 1 && m.role === 'user' && images.length > 0) {
      const parts = [{ type: 'text', text: m.content }];
      for (const img of images) parts.push({ type: 'image_url', image_url: { url: `data:${img.mimeType || 'image/png'};base64,${img.base64}` } });
      apiMessages.push({ role: 'user', content: parts });
    } else {
      apiMessages.push({ role: m.role, content: m.content });
    }
  });

  const tools = enableTools
    ? getToolDefinitions(config.accessLevel, config.env).map((t) => ({ type: 'function', function: { name: t.name, description: t.description, parameters: t.parameters } }))
    : [];

  let fullText = '';
  let inputTokens = 0;
  let outputTokens = 0;
  let finishReason = '';
  const toolLog = [];
  const headers = new Headers({ 'Content-Type': 'application/json' });
  if (apiKey) headers.set('Authorization', `Bearer ${apiKey}`);

  for (let round = 0; round < MAX_TOOL_ROUNDS; round++) {
    const lastRound = round === MAX_TOOL_ROUNDS - 1;
    const body = { model, messages: apiMessages, stream: true };
    if (providerName === 'openai') body.stream_options = { include_usage: true };
    if (tools.length) {
      body.tools = tools;
      // The last round must answer in words; the tools stay declared because the history refers to them.
      if (lastRound) body.tool_choice = 'none';
    }
    let res;
    try {
      res = await providerFetch(providerName, endpointUrl, headers, body, signal);
    } catch (err) {
      // Older LM Studio / llama.cpp builds reject tool_choice; ask once more without it.
      if (!(providerName === 'local' && body.tool_choice && err.status === 400)) throw err;
      delete body.tool_choice;
      res = await providerFetch(providerName, endpointUrl, headers, body, signal);
    }

    const pendingTools = new Map();
    let roundText = '';
    for await (const parsed of sseJson(res)) {
      if (parsed.error) throw new Error(`${providerName}: ${errorText(parsed.error)}`);
      if (parsed.usage) { inputTokens += parsed.usage.prompt_tokens || 0; outputTokens += parsed.usage.completion_tokens || 0; }
      const choice = parsed.choices?.[0];
      if (choice?.finish_reason) finishReason = choice.finish_reason;
      const delta = choice?.delta;
      if (!delta) continue;
      if (delta.content) { roundText += delta.content; fullText += delta.content; onEvent({ type: 'delta', text: delta.content }); }
      if (delta.tool_calls) {
        for (const tc of delta.tool_calls) {
          const idx = tc.index ?? 0;
          const cur = pendingTools.get(idx) || { id: '', name: '', arguments: '' };
          if (tc.id) cur.id = tc.id;
          if (tc.function?.name) cur.name += tc.function.name;
          if (tc.function?.arguments) cur.arguments += tc.function.arguments;
          pendingTools.set(idx, cur);
        }
      }
    }
    if (pendingTools.size === 0) break;
    if (lastRound) {
      // Tool calls that arrive despite tool_choice 'none' are dropped, not run.
      finishReason = 'tool round limit';
      break;
    }
    const calls = [...pendingTools.values()];
    apiMessages.push({ role: 'assistant', content: roundText || null, tool_calls: calls.map((c) => ({ id: c.id, type: 'function', function: { name: c.name, arguments: c.arguments } })) });
    for (const c of calls) {
      let args;
      try { args = JSON.parse(c.arguments || '{}'); } catch { args = null; }
      const { content } = await runTool(c.name, args, config, signal, onEvent, toolLog);
      apiMessages.push({ role: 'tool', tool_call_id: c.id, content });
    }
  }
  requireReply(providerName, fullText, finishReason);
  return { text: fullText, provider: providerName, model, usage: { inputTokens, outputTokens }, toolLog };
}

async function runAnthropic({ messages, systemPrompt, images, enableTools, config, signal, onEvent }) {
  const env = config.env;
  const model = modelFor('anthropic', env);
  const configuredMaxTokens = Number.parseInt(env.ANTHROPIC_MAX_TOKENS, 10);
  // max_tokens caps thinking plus answer on current models, so the default is generous; the request streams.
  const maxTokens = configuredMaxTokens > 0 ? configuredMaxTokens : ANTHROPIC_MAX_TOKENS;
  const effort = String(env.ANTHROPIC_EFFORT || '').trim().toLowerCase();
  // The Messages API needs a user turn first; a failed ask can leave the history starting with a reply.
  const firstUser = messages.findIndex((m) => m.role !== 'assistant');
  const turns = messages.slice(Math.max(firstUser, 0));
  const apiMessages = turns.map((m, idx) => {
    if (idx === turns.length - 1 && m.role === 'user' && images.length > 0) {
      const blocks = images.map((img) => ({ type: 'image', source: { type: 'base64', media_type: img.mimeType || 'image/png', data: img.base64 } }));
      blocks.push({ type: 'text', text: m.content });
      return { role: 'user', content: blocks };
    }
    return { role: m.role === 'assistant' ? 'assistant' : 'user', content: m.content };
  });
  const tools = enableTools
    ? getToolDefinitions(config.accessLevel, env).map((t) => ({ name: t.name, description: t.description, input_schema: t.parameters }))
    : [];
  const headers = new Headers({ 'Content-Type': 'application/json', 'anthropic-version': '2023-06-01' });
  headers.set('x-api-key', env.ANTHROPIC_API_KEY);
  const endpointUrl = `${baseUrl(env, 'ANTHROPIC_BASE_URL', 'https://api.anthropic.com')}/v1/messages`;

  let fullText = '';
  let inputTokens = 0;
  let outputTokens = 0;
  let stopReason = '';
  const toolLog = [];
  const addNote = (text) => {
    const note = `\n\n${text}`;
    fullText += note;
    onEvent({ type: 'delta', text: note });
  };

  // system, tools and output_config stay identical on every round and apiMessages is append-only:
  // thinking-block signatures are bound to the conversation before them.
  for (let round = 0; round < MAX_TOOL_ROUNDS; round++) {
    const lastRound = round === MAX_TOOL_ROUNDS - 1;
    const body = { model, max_tokens: maxTokens, messages: apiMessages, stream: true };
    if (systemPrompt) body.system = systemPrompt;
    // Effort is the supported latency lever (thinking cannot be switched off on current models);
    // older models reject the field, so it is sent only when asked for.
    if (ANTHROPIC_EFFORTS.includes(effort)) body.output_config = { effort };
    if (tools.length) {
      body.tools = tools;
      // The last round must answer in words. The history holds tool_use blocks, so tools stay declared.
      if (lastRound) body.tool_choice = { type: 'none' };
    }
    const res = await providerFetch('anthropic', endpointUrl, headers, body, signal);

    // Every content block is kept in order, exactly as the API sent it, so the assistant turn
    // can be replayed unchanged (thinking blocks and their signatures included) in a tool loop.
    const blocks = [];
    const toolJson = new Map();
    const invalidToolIds = new Set();
    let roundOutputTokens = 0;
    stopReason = '';
    for await (const ev of sseJson(res)) {
      if (ev.type === 'error') throw new Error(`anthropic: ${errorText(ev.error)}`);
      if (ev.type === 'message_start') {
        inputTokens += ev.message?.usage?.input_tokens || 0;
      } else if (ev.type === 'message_delta') {
        if (ev.delta?.stop_reason) stopReason = ev.delta.stop_reason;
        if (ev.usage?.output_tokens) roundOutputTokens = ev.usage.output_tokens;
      } else if (ev.type === 'content_block_start' && ev.content_block) {
        blocks[ev.index] = { ...ev.content_block };
      } else if (ev.type === 'content_block_delta' && blocks[ev.index] && ev.delta) {
        const block = blocks[ev.index];
        const d = ev.delta;
        if (d.type === 'text_delta' && d.text) {
          block.text = (block.text || '') + d.text;
          fullText += d.text;
          onEvent({ type: 'delta', text: d.text });
        } else if (d.type === 'thinking_delta') {
          block.thinking = (block.thinking || '') + (d.thinking || '');
        } else if (d.type === 'signature_delta') {
          block.signature = d.signature;
        } else if (d.type === 'input_json_delta') {
          // Buffered outside the block: a replayed block may carry API fields only.
          toolJson.set(ev.index, (toolJson.get(ev.index) || '') + (d.partial_json || ''));
        }
      } else if (ev.type === 'content_block_stop' && blocks[ev.index]?.type === 'tool_use') {
        const block = blocks[ev.index];
        try {
          block.input = JSON.parse(toolJson.get(ev.index) || '{}');
        } catch {
          invalidToolIds.add(block.id);
        }
      }
    }
    outputTokens += roundOutputTokens;

    // Once text has streamed it is kept: failing here would discard what the tablet already shows.
    if (stopReason === 'refusal') {
      if (!fullText.trim()) throw new Error('Claude declined this request.');
      addNote('[Claude stopped here and declined to continue.]');
      break;
    }
    if (stopReason === 'max_tokens') {
      if (!fullText.trim()) throw new Error('Claude hit the length limit before writing a reply. Raise ANTHROPIC_MAX_TOKENS or lower ANTHROPIC_EFFORT.');
      addNote('[Reply cut off at the length limit.]');
      break;
    }
    const toolUses = blocks.filter((b) => b?.type === 'tool_use');
    if (stopReason !== 'tool_use' || toolUses.length === 0) break;
    if (lastRound) {
      stopReason = 'tool round limit';
      break;
    }
    // Empty text blocks are rejected by the API; thinking blocks go back even when their text is empty.
    apiMessages.push({ role: 'assistant', content: blocks.filter((b) => b && !(b.type === 'text' && !b.text)) });
    const results = [];
    for (const tu of toolUses) {
      const { content, failed } = await runTool(tu.name, invalidToolIds.has(tu.id) ? null : tu.input, config, signal, onEvent, toolLog);
      results.push({ type: 'tool_result', tool_use_id: tu.id, content, ...(failed ? { is_error: true } : {}) });
    }
    apiMessages.push({ role: 'user', content: results });
  }
  requireReply('anthropic', fullText, stopReason);
  return { text: fullText, provider: 'anthropic', model, usage: { inputTokens, outputTokens }, toolLog };
}

async function runGemini({ messages, systemPrompt, images, config, signal, onEvent }) {
  const env = config.env;
  const model = modelFor('gemini', env);
  const contents = messages.map((m, idx) => {
    const parts = [{ text: m.content }];
    if (idx === messages.length - 1 && m.role === 'user' && images.length > 0) {
      for (const img of images) parts.push({ inline_data: { mime_type: img.mimeType || 'image/png', data: img.base64 } });
    }
    return { role: m.role === 'assistant' ? 'model' : 'user', parts };
  });
  const headers = new Headers({ 'Content-Type': 'application/json', Accept: 'text/event-stream' });
  headers.set('x-goog-api-key', env.GEMINI_API_KEY);
  const res = await providerFetch(
    'gemini',
    `${baseUrl(env, 'GEMINI_BASE_URL', 'https://generativelanguage.googleapis.com')}/v1beta/models/${encodeURIComponent(model)}:streamGenerateContent?alt=sse`,
    headers,
    { contents, ...(systemPrompt ? { system_instruction: { parts: [{ text: systemPrompt }] } } : {}) },
    signal,
  );

  let fullText = '';
  let inputTokens = 0;
  let outputTokens = 0;
  let blockReason = '';
  let finishReason = '';
  for await (const parsed of sseJson(res)) {
    if (parsed.error) throw new Error(`gemini: ${errorText(parsed.error)}`);
    if (parsed.usageMetadata) {
      inputTokens = parsed.usageMetadata.promptTokenCount || inputTokens;
      outputTokens = parsed.usageMetadata.candidatesTokenCount || outputTokens;
    }
    blockReason = parsed.promptFeedback?.blockReason || blockReason;
    finishReason = parsed.candidates?.[0]?.finishReason || finishReason;
    const chunk = parsed.candidates?.[0]?.content?.parts?.map((p) => p.text || '').join('') || '';
    if (chunk) {
      fullText += chunk;
      onEvent({ type: 'delta', text: chunk });
    }
  }
  // Judged only after the stream and only without text: a safety finish after real text keeps that text.
  if (!fullText.trim() && (blockReason || (finishReason && !['STOP', 'MAX_TOKENS'].includes(finishReason)))) {
    throw new Error(`Gemini blocked the request (${blockReason || finishReason})`);
  }
  requireReply('gemini', fullText, finishReason);
  return { text: fullText, provider: 'gemini', model, usage: { inputTokens, outputTokens }, toolLog: [] };
}

async function runOllama({ messages, systemPrompt, config, signal, onEvent }) {
  const env = config.env;
  const model = modelFor('ollama', env);
  const apiMessages = systemPrompt ? [{ role: 'system', content: systemPrompt }, ...messages] : messages;
  const res = await providerFetch(
    'ollama',
    `${baseUrl(env, 'OLLAMA_BASE_URL', 'http://localhost:11434')}/api/chat`,
    { 'Content-Type': 'application/json' },
    { model, messages: apiMessages, stream: true },
    signal,
  );
  let fullText = '';
  let inputTokens = 0;
  let outputTokens = 0;
  for await (const line of streamLines(res)) {
    let parsed;
    try { parsed = JSON.parse(line); } catch { continue; }
    if (parsed.error) throw new Error(`ollama: ${errorText(parsed.error)}`);
    if (parsed.message?.content) { fullText += parsed.message.content; onEvent({ type: 'delta', text: parsed.message.content }); }
    if (parsed.done) { inputTokens = parsed.prompt_eval_count || 0; outputTokens = parsed.eval_count || 0; }
  }
  requireReply('ollama', fullText);
  return { text: fullText, provider: 'ollama', model, usage: { inputTokens, outputTokens }, toolLog: [] };
}

export async function generateArtwork({ prompt, config, signal }) {
  const env = config.env;
  if (!env.OPENAI_API_KEY) throw new Error('Image generation requires OpenAI API configuration on the gateway.');
  const model = env.OPENAI_IMAGE_MODEL || 'gpt-image-1';
  const headers = new Headers({ 'Content-Type': 'application/json' });
  headers.set('Authorization', `Bearer ${env.OPENAI_API_KEY}`);
  const res = await providerFetch(
    'openai images',
    `${baseUrl(env, 'OPENAI_BASE_URL', 'https://api.openai.com/v1')}/images/generations`,
    headers,
    { model, prompt, size: '1024x1024' },
    signal,
  );
  const data = await res.json();
  const b64 = data.data?.[0]?.b64_json;
  if (!b64) throw new Error('Image API did not return base64 image data');
  return { base64: b64, mimeType: 'image/png', model };
}
