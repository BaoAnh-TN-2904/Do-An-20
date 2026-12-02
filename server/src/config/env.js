import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import dotenv from 'dotenv';

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);

export const SERVER_ROOT = path.resolve(__dirname, '..', '..');
export const REPO_ROOT = path.resolve(SERVER_ROOT, '..');

function resolveFirstExisting(candidates) {
  for (const filePath of candidates) {
    if (fs.existsSync(filePath)) return filePath;
  }
  return candidates[0];
}

export const ENV_PATH = resolveFirstExisting([
  path.join(REPO_ROOT, '.env'),
  path.join(SERVER_ROOT, '.env')
]);

export const ENV_AI_PATH = resolveFirstExisting([
  path.join(REPO_ROOT, '.env.ai'),
  path.join(SERVER_ROOT, '.env.ai')
]);

// Load .env into process.env without overriding externally injected env vars
if (fs.existsSync(ENV_PATH)) {
  dotenv.config({ path: ENV_PATH });
}

export function getServerConfig() {
  const rawDbPath = process.env.DB_PATH || './data/doan20.db';
  const dbPath = path.isAbsolute(rawDbPath)
    ? rawDbPath
    : path.resolve(SERVER_ROOT, rawDbPath);

  return {
    port: Number.parseInt(process.env.SERVER_PORT || '3000', 10) || 3000,
    jwtSecret: process.env.JWT_SECRET || 'doan20_dev_jwt_secret',
    dbPath,
    mqtt: {
      host: process.env.MQTT_HOST || 'broker.hivemq.com',
      port: Number.parseInt(process.env.MQTT_PORT || '1883', 10) || 1883,
      topicPrefix: process.env.MQTT_TOPIC_PREFIX || 'doan20/'
    },
    seed: {
      adminEmail: (process.env.SEED_ADMIN_EMAIL || 'admin@doan20.local').trim().toLowerCase(),
      adminPassword: process.env.SEED_ADMIN_PASSWORD || '123456',
      adminName: process.env.SEED_ADMIN_NAME || 'Chủ nhà trọ',
      userEmail: (process.env.SEED_USER_EMAIL || 'user@doan20.local').trim().toLowerCase(),
      userPassword: process.env.SEED_USER_PASSWORD || '123456',
      userName: process.env.SEED_USER_NAME || 'Nguyễn Văn Nam',
      userPhone: process.env.SEED_USER_PHONE || '0901234567'
    }
  };
}

function parseBool(value, defaultValue = false) {
  if (value === undefined || value === null || value === '') return defaultValue;
  return ['true', '1', 'yes', 'on'].includes(String(value).trim().toLowerCase());
}

/**
 * Reads .env.ai fresh on each call so updating AI model paths or keys
 * takes effect immediately without restarting the server or rebuilding the APK.
 */
export function loadAiConfig() {
  let fileVars = {};
  if (fs.existsSync(ENV_AI_PATH)) {
    const raw = fs.readFileSync(ENV_AI_PATH, 'utf8');
    fileVars = dotenv.parse(raw);
  }

  const getVar = (key, fallback = '') => {
    if (process.env[key] !== undefined && process.env[key] !== '') {
      return process.env[key];
    }
    return fileVars[key] ?? fallback;
  };

  const buildProvider = (id, prefix, defaults) => {
    const enabled = parseBool(getVar(`${prefix}_ENABLED`), defaults.enabled);
    const name = getVar(`${prefix}_NAME`, defaults.name).trim();
    const type = getVar(`${prefix}_TYPE`, defaults.type).trim();
    const baseUrl = getVar(`${prefix}_BASE_URL`, defaults.baseUrl).trim().replace(/\/+$/, '');
    const model = getVar(`${prefix}_MODEL`, defaults.model).trim();
    const apiKey = getVar(`${prefix}_API_KEY`, '').trim();

    return {
      id,
      enabled,
      name,
      type,
      baseUrl,
      model,
      apiKey,
      hasApiKey: apiKey.length > 0
    };
  };

  const providers = {
    primary: buildProvider('primary', 'AI_PRIMARY', {
      enabled: true,
      name: 'Google AI Studio',
      type: 'google_genai',
      baseUrl: 'https://generativelanguage.googleapis.com/v1beta',
      model: 'gemini-3.5-flash-lite'
    }),
    fallback: buildProvider('fallback', 'AI_FALLBACK', {
      enabled: true,
      name: 'OpenRouter Vision',
      type: 'openai_compatible',
      baseUrl: 'https://openrouter.ai/api/v1',
      model: 'nvidia/nemotron-3.5-super-vl:free'
    }),
    local: buildProvider('local', 'AI_LOCAL', {
      enabled: false,
      name: 'Local / Custom OpenAI-compatible',
      type: 'openai_compatible',
      baseUrl: 'http://localhost:11434/v1',
      model: 'gemma3:12b'
    })
  };

  const rawOrder = getVar('AI_PROVIDER_ORDER', 'primary,fallback,local');
  const providerOrder = rawOrder
    .split(',')
    .map((s) => s.trim().toLowerCase())
    .filter((id) => Object.hasOwn(providers, id));

  return {
    envAiPath: ENV_AI_PATH,
    timeoutMs: Number.parseInt(getVar('AI_TIMEOUT_MS', '25000'), 10) || 25000,
    providerOrder: providerOrder.length > 0 ? providerOrder : ['primary', 'fallback', 'local'],
    providers
  };
}
