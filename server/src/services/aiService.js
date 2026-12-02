import { loadAiConfig } from '../config/env.js';

const ITEM_CATEGORIES = ['Nội thất', 'Điện tử', 'Đồ dùng cá nhân', 'Khác'];

const ANALYZE_PROMPT = `Bạn là trợ lý nhận diện đồ dùng trong phòng trọ/căn hộ bằng tiếng Việt.
Hãy quan sát ảnh và trả về DUY NHẤT một đối tượng JSON hợp lệ (không thêm markdown, không giải thích) theo mẫu:
{
  "name": "Tên ngắn gọn bằng tiếng Việt của vật dụng (vd: Quạt đứng, Đèn bàn LED, Bàn học gỗ)",
  "category": "Một trong 4 giá trị chính xác: Nội thất | Điện tử | Đồ dùng cá nhân | Khác",
  "note": "Mô tả ngắn đặc điểm của riêng vật dụng như màu sắc, chất liệu, kích cỡ hoặc tình trạng (1 câu tiếng Việt)",
  "isElectronic": true
}
Quy tắc:
- Chỉ mô tả bản thân vật dụng; TUYỆT ĐỐI KHÔNG mô tả bối cảnh chụp hay bàn tay người chụp (không viết các cụm như "cầm trên tay", "đang cầm", "trong ảnh", "trên nền", "đặt trên bàn").
- Nếu là thiết bị dùng điện / công tắc / đèn / quạt / điều hòa / nồi cơm / bình nóng lạnh -> category là "Điện tử" và isElectronic là true.
- Nếu là bàn, ghế, tủ, giường, kệ -> category là "Nội thất" và isElectronic là false.
- Nếu là balo, sách vở, quần áo, đồ dùng riêng -> category là "Đồ dùng cá nhân" và isElectronic là false.`;

function normalizeImageDataUrl(rawImage) {
  const trimmed = String(rawImage ?? '').trim();
  if (!trimmed) return null;

  if (trimmed.startsWith('data:image/')) {
    const commaIdx = trimmed.indexOf(',');
    if (commaIdx === -1) return null;
    const meta = trimmed.slice(5, commaIdx);
    const mimeType = meta.split(';')[0] || 'image/jpeg';
    const base64Data = trimmed.slice(commaIdx + 1).trim();
    if (!base64Data) return null;
    return { mimeType, base64Data, dataUrl: trimmed };
  }

  return {
    mimeType: 'image/jpeg',
    base64Data: trimmed,
    dataUrl: `data:image/jpeg;base64,${trimmed}`
  };
}

function normalizeCategory(rawCategory, isElectronic) {
  const value = String(rawCategory ?? '').trim().toLowerCase();
  if (value.includes('điện') || value.includes('electronic')) return 'Điện tử';
  if (value.includes('nội thất') || value.includes('furniture')) return 'Nội thất';
  if (value.includes('cá nhân') || value.includes('personal')) return 'Đồ dùng cá nhân';
  if (value.includes('khác') || value.includes('other')) return 'Khác';
  if (isElectronic) return 'Điện tử';
  return ITEM_CATEGORIES[3];
}

function extractJsonObject(text) {
  const raw = String(text ?? '').trim();
  if (!raw) throw new Error('Model trả về nội dung rỗng');

  const withoutFence = raw
    .replace(/^```json\s*/i, '')
    .replace(/^```\s*/i, '')
    .replace(/```$/i, '')
    .trim();

  const start = withoutFence.indexOf('{');
  const end = withoutFence.lastIndexOf('}');
  const jsonSlice = start !== -1 && end > start
    ? withoutFence.slice(start, end + 1)
    : withoutFence;

  const parsed = JSON.parse(jsonSlice);
  const isElectronic = Boolean(parsed.isElectronic) ||
    String(parsed.category ?? '').toLowerCase().includes('điện');
  const category = normalizeCategory(parsed.category, isElectronic);

  return {
    name: String(parsed.name ?? '').trim().slice(0, 120),
    category,
    note: String(parsed.note ?? '').trim().slice(0, 300),
    isElectronic: category === 'Điện tử' || isElectronic
  };
}

function isProviderConfigured(provider) {
  if (!provider.enabled || !provider.baseUrl || !provider.model) return false;
  if (provider.id === 'local') return true;
  return provider.hasApiKey;
}

async function callGoogleTextOrVision(provider, { parts, maxOutputTokens = 1024 }, timeoutMs, fetchImpl) {
  const url = `${provider.baseUrl}/models/${encodeURIComponent(provider.model)}:generateContent?key=${encodeURIComponent(provider.apiKey)}`;
  const body = {
    contents: [{ parts }],
    generationConfig: {
      temperature: 0.25,
      maxOutputTokens
    }
  };

  const res = await fetchImpl(url, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(body),
    signal: AbortSignal.timeout(timeoutMs)
  });

  const data = await res.json().catch(() => ({}));
  if (!res.ok) {
    const msg = data?.error?.message || `HTTP ${res.status}`;
    throw new Error(`${provider.name}: ${msg}`);
  }

  const text = data?.candidates?.[0]?.content?.parts
    ?.map((p) => p?.text || '')
    .join('\n')
    .trim();

  if (!text) throw new Error('Model trả về nội dung rỗng');
  return text;
}

async function callOpenAiTextOrVision(provider, { messages, maxTokens = 1024 }, timeoutMs, fetchImpl) {
  const url = `${provider.baseUrl}/chat/completions`;
  const headers = { 'Content-Type': 'application/json' };
  if (provider.apiKey) {
    headers.Authorization = `Bearer ${provider.apiKey}`;
  }

  const body = {
    model: provider.model,
    temperature: 0.25,
    max_tokens: maxTokens,
    messages
  };

  const res = await fetchImpl(url, {
    method: 'POST',
    headers,
    body: JSON.stringify(body),
    signal: AbortSignal.timeout(timeoutMs)
  });

  const data = await res.json().catch(() => ({}));
  if (!res.ok) {
    const msg = data?.error?.message || `HTTP ${res.status}`;
    throw new Error(`${provider.name}: ${msg}`);
  }

  const content = data?.choices?.[0]?.message?.content;
  const text = Array.isArray(content)
    ? content.map((part) => part?.text || '').join('\n').trim()
    : String(content ?? '').trim();

  if (!text) throw new Error('Model trả về nội dung rỗng');
  return text;
}

async function runWithProviderFallback(invokeProvider, fetchImpl) {
  const config = loadAiConfig();
  const candidates = config.providerOrder
    .map((id) => config.providers[id])
    .filter((p) => isProviderConfigured(p));

  if (candidates.length === 0) {
    const err = new Error(
      'Chưa cấu hình API Key hoặc đường dẫn model AI trong file .env.ai. Vui lòng mở .env.ai để điền AI_PRIMARY_API_KEY hoặc AI_FALLBACK_API_KEY.'
    );
    err.statusCode = 503;
    err.code = 'AI_NOT_CONFIGURED';
    throw err;
  }

  const failures = [];
  for (const provider of candidates) {
    try {
      const value = await invokeProvider(provider, config.timeoutMs, fetchImpl);
      return {
        providerId: provider.id,
        providerName: provider.name,
        model: provider.model,
        value
      };
    } catch (error) {
      failures.push(`${provider.id} (${provider.model}): ${error.message}`);
    }
  }

  const err = new Error(`Không thể kết nối các model AI đã cấu hình. Chi tiết: ${failures.join(' | ')}`);
  err.statusCode = 503;
  err.code = 'AI_UNAVAILABLE';
  throw err;
}

export function getAiStatusSummary() {
  const config = loadAiConfig();
  const providers = config.providerOrder.map((id) => {
    const p = config.providers[id];
    return {
      id: p.id,
      name: p.name,
      type: p.type,
      enabled: p.enabled,
      configured: isProviderConfigured(p),
      baseUrl: p.baseUrl,
      model: p.model,
      hasApiKey: p.hasApiKey
    };
  });

  return {
    configFile: '.env.ai',
    providerOrder: config.providerOrder,
    timeoutMs: config.timeoutMs,
    anyReady: providers.some((p) => p.configured),
    providers
  };
}

export async function analyzeItemImage(rawImageBase64, fetchImpl = fetch) {
  const image = normalizeImageDataUrl(rawImageBase64);
  if (!image) {
    const err = new Error('Vui lòng chọn hoặc chụp ảnh hợp lệ trước khi phân tích.');
    err.statusCode = 400;
    err.code = 'INVALID_IMAGE';
    throw err;
  }

  const outcome = await runWithProviderFallback(async (provider, timeoutMs, f) => {
    const text = provider.type === 'google_genai'
      ? await callGoogleTextOrVision(
          provider,
          {
            parts: [
              { text: ANALYZE_PROMPT },
              { inline_data: { mime_type: image.mimeType, data: image.base64Data } }
            ]
          },
          timeoutMs,
          f
        )
      : await callOpenAiTextOrVision(
          provider,
          {
            messages: [
              {
                role: 'user',
                content: [
                  { type: 'text', text: ANALYZE_PROMPT },
                  { type: 'image_url', image_url: { url: image.dataUrl } }
                ]
              }
            ]
          },
          timeoutMs,
          f
        );
    return extractJsonObject(text);
  }, fetchImpl);

  return {
    providerId: outcome.providerId,
    providerName: outcome.providerName,
    model: outcome.model,
    result: outcome.value
  };
}

function normalizeProposedDevice(raw) {
  if (!raw || typeof raw !== 'object') return null;
  const device = raw.device && typeof raw.device === 'object' ? raw.device : raw;
  const name = String(device.name ?? '').trim().slice(0, 120);
  if (!name) return null;

  const isElectronicRaw = Boolean(device.isElectronic) ||
    String(device.category ?? '').toLowerCase().includes('điện');
  const categoryDisplay = normalizeCategory(device.category, isElectronicRaw);
  const categoryKey =
    categoryDisplay === 'Điện tử' ? 'electronics'
      : categoryDisplay === 'Nội thất' ? 'furniture'
        : categoryDisplay === 'Đồ dùng cá nhân' ? 'personal_items'
          : 'other';

  const gpioPin = categoryKey === 'electronics'
    ? Math.max(0, Number.parseInt(device.gpioPin ?? '0', 10) || 0)
    : 0;
  const purchasePrice = String(device.purchasePrice ?? '0').replace(/[^0-9]/g, '') || '0';
  const status = String(device.status ?? 'active').trim().toLowerCase() === 'broken' ? 'broken' : 'active';
  const note = String(device.note ?? '').trim().slice(0, 300);

  return {
    name,
    category: categoryKey,
    categoryDisplay,
    purchasePrice,
    gpioPin,
    status,
    note
  };
}

function extractChatReplyAndAction(rawText) {
  const full = String(rawText ?? '').trim();
  const match = full.match(/<ACTION_JSON>\s*([\s\S]*?)\s*<\/ACTION_JSON>/i);
  if (!match) {
    return { reply: full, proposedDevice: null };
  }

  const reply = full.replace(match[0], '').trim();
  let proposedDevice = null;
  try {
    const cleanedJson = match[1]
      .replace(/^```json\s*/i, '')
      .replace(/^```\s*/i, '')
      .replace(/```$/i, '')
      .trim();
    const parsed = JSON.parse(cleanedJson);
    if (!parsed.type || String(parsed.type).toUpperCase() === 'CREATE_DEVICE') {
      proposedDevice = normalizeProposedDevice(parsed);
    }
  } catch {
    proposedDevice = null;
  }

  return {
    reply: reply || (proposedDevice ? `Mình đã chuẩn bị thông tin "${proposedDevice.name}". Bạn kiểm tra và bấm Xác nhận thêm nhé.` : full),
    proposedDevice
  };
}

/**
 * Context-injected Q&A assistant scoped strictly to the authenticated user's room & authorized devices.
 */
export async function chatWithRoomContext({ user, room, devices, message, history = [] }, fetchImpl = fetch) {
  const question = String(message ?? '').trim();
  if (!question) {
    const err = new Error('Vui lòng nhập câu hỏi cho trợ lý AI.');
    err.statusCode = 400;
    err.code = 'EMPTY_MESSAGE';
    throw err;
  }

  // Strip imageBase64 to keep context compact & within free-tier token limits
  const compactDevices = (devices || []).map((d) => ({
    name: d.name,
    category: d.category,
    ownerType: d.ownerType === 'room' ? 'Tài sản phòng' : 'Đồ cá nhân',
    status: d.status === 'broken' ? 'Hỏng' : 'Hoạt động',
    isOn: Boolean(d.isOn),
    gpioPin: Number(d.gpioPin || 0),
    purchasePrice: Number(String(d.purchasePrice || '0').replace(/[^0-9]/g, '') || 0),
    note: d.note || ''
  }));

  const contextPayload = {
    user: {
      fullName: user.fullName,
      role: user.role === 'admin' ? 'Chủ nhà (admin)' : 'Người thuê (user)'
    },
    room: room
      ? {
          roomName: room.roomName,
          floor: room.floor,
          price: room.price,
          capacity: room.capacity,
          status: room.status,
          esp32Id: room.esp32Id || 'Chưa gắn'
        }
      : null,
    totalItems: compactDevices.length,
    items: compactDevices
  };

  const systemInstruction = `Bạn là Trợ lý ảo Gọn Phòng của ứng dụng quản lý phòng trọ Gọn Phòng (Do-An-20).
Hãy trả lời tự nhiên bằng tiếng Việt dựa trên dữ liệu JSON hiện tại dưới đây (không bịa đặt thiết bị không có trong danh sách).

Nếu người dùng yêu cầu THÊM một vật dụng/thiết bị mới (và đã nêu rõ tên vật dụng), hãy trả lời ngắn gọn kèm ĐÚNG 1 khối <ACTION_JSON> ở cuối câu trả lời theo mẫu:
<ACTION_JSON>{"type":"CREATE_DEVICE","device":{"name":"Tên vật dụng","category":"Nội thất | Điện tử | Đồ dùng cá nhân | Khác","purchasePrice":"0","gpioPin":0,"status":"active","note":""}}</ACTION_JSON>
Quy ước cho ACTION_JSON:
- Chỉ tạo ACTION_JSON khi người dùng muốn thêm vật dụng mới và đã có tên vật dụng cụ thể (nếu chưa có tên thì hỏi lại tên, không xuất ACTION_JSON).
- Nếu không nói giá -> purchasePrice là "0" (chỉ ghi số VNĐ, vd "350000" cho 350k).
- Nếu không nói chân GPIO -> gpioPin là 0 (chỉ đồ Điện tử mới có gpioPin > 0).
- Nếu câu hỏi chỉ là hỏi đáp bình thường -> KHÔNG xuất thẻ <ACTION_JSON>.

Dữ liệu hiện tại:
${JSON.stringify(contextPayload)}`;

  const recentHistory = Array.isArray(history)
    ? history
        .slice(-6)
        .filter((h) => h && typeof h.text === 'string' && h.text.trim())
        .map((h) => ({
          role: h.role === 'assistant' ? 'assistant' : 'user',
          text: h.text.trim().slice(0, 500)
        }))
    : [];

  const outcome = await runWithProviderFallback(async (provider, timeoutMs, f) => {
    if (provider.type === 'google_genai') {
      const historyBlock = recentHistory
        .map((h) => `${h.role === 'assistant' ? 'Trợ lý' : 'Người dùng'}: ${h.text}`)
        .join('\n');
      const fullPrompt = [
        systemInstruction,
        historyBlock ? `Lịch sử gần đây:\n${historyBlock}` : '',
        `Câu hỏi hiện tại của người dùng: ${question}`
      ]
        .filter(Boolean)
        .join('\n\n');

      return callGoogleTextOrVision(
        provider,
        { parts: [{ text: fullPrompt }], maxOutputTokens: 1024 },
        timeoutMs,
        f
      );
    }

    const messages = [
      { role: 'system', content: systemInstruction },
      ...recentHistory.map((h) => ({ role: h.role, content: h.text })),
      { role: 'user', content: question }
    ];
    return callOpenAiTextOrVision(provider, { messages, maxTokens: 1024 }, timeoutMs, f);
  }, fetchImpl);

  const { reply, proposedDevice } = extractChatReplyAndAction(outcome.value);

  return {
    providerId: outcome.providerId,
    providerName: outcome.providerName,
    model: outcome.model,
    reply,
    proposedDevice
  };
}
