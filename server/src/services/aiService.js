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

function categoryKeyFromDisplay(categoryDisplay) {
  if (categoryDisplay === 'Điện tử') return 'electronics';
  if (categoryDisplay === 'Nội thất') return 'furniture';
  if (categoryDisplay === 'Đồ dùng cá nhân') return 'personal_items';
  return 'other';
}

function categoryDisplayFromKey(categoryKey) {
  const key = String(categoryKey ?? '').trim().toLowerCase();
  if (key === 'electronics' || key === 'electronic' || key === 'điện tử') return 'Điện tử';
  if (key === 'furniture' || key === 'nội thất') return 'Nội thất';
  if (key === 'personal_items' || key === 'đồ dùng cá nhân') return 'Đồ dùng cá nhân';
  return 'Khác';
}

function normalizeProposedDevice(raw, fallbackDevice = null) {
  if (!raw || typeof raw !== 'object') return null;
  const device = raw.device && typeof raw.device === 'object' ? raw.device : raw;

  const fallbackName = fallbackDevice?.name || '';
  const name = String(device.name ?? fallbackName).trim().slice(0, 120);
  if (!name) return null;

  const rawCat = device.category !== undefined ? device.category : fallbackDevice?.category;
  const isElectronicRaw = Boolean(device.isElectronic) ||
    String(rawCat ?? '').toLowerCase().includes('điện') ||
    String(rawCat ?? '').toLowerCase().includes('electronic');
  const categoryDisplay = normalizeCategory(rawCat, isElectronicRaw);
  const categoryKey = categoryKeyFromDisplay(categoryDisplay);

  const rawGpio = device.gpioPin !== undefined ? device.gpioPin : fallbackDevice?.gpioPin;
  const gpioPin = categoryKey === 'electronics'
    ? Math.max(0, Number.parseInt(rawGpio ?? '0', 10) || 0)
    : 0;

  const rawPrice = device.purchasePrice !== undefined ? device.purchasePrice : fallbackDevice?.purchasePrice;
  const purchasePrice = String(rawPrice ?? '0').replace(/[^0-9]/g, '') || '0';

  const rawStatus = device.status !== undefined ? device.status : fallbackDevice?.status;
  const status = String(rawStatus ?? 'active').trim().toLowerCase() === 'broken' ? 'broken' : 'active';

  const rawNote = device.note !== undefined ? device.note : fallbackDevice?.note;
  const note = String(rawNote ?? '').trim().slice(0, 300);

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

function findMatchingDevice(devices, deviceId, rawDevice, targetRoomId = '') {
  const list = Array.isArray(devices) ? devices : [];
  const idStr = String(deviceId ?? '').trim();
  if (idStr) {
    const byId = list.find((d) => d.id === idStr);
    if (byId) return byId;
  }
  const scopedList = targetRoomId ? list.filter((d) => d.roomId === targetRoomId) : list;
  const candidateName = String(rawDevice?.targetName || rawDevice?.name || '').trim().toLowerCase();
  if (candidateName) {
    const exact = scopedList.find((d) => String(d.name || '').trim().toLowerCase() === candidateName)
      || list.find((d) => String(d.name || '').trim().toLowerCase() === candidateName);
    if (exact) return exact;
    return scopedList.find((d) => String(d.name || '').trim().toLowerCase().includes(candidateName))
      || list.find((d) => String(d.name || '').trim().toLowerCase().includes(candidateName))
      || null;
  }
  return null;
}

function findMatchingRoom(rooms, roomId, roomName, fallbackRoom = null) {
  const list = Array.isArray(rooms) ? rooms : [];
  const idStr = String(roomId ?? '').trim();
  if (idStr) {
    const byId = list.find((r) => r.id === idStr);
    if (byId) return byId;
  }
  const nameStr = String(roomName ?? '').trim().toLowerCase();
  if (nameStr) {
    const exact = list.find((r) => String(r.roomName || '').trim().toLowerCase() === nameStr);
    if (exact) return exact;
    const partial = list.find((r) => String(r.roomName || '').trim().toLowerCase().includes(nameStr))
      || list.find((r) => nameStr.includes(String(r.roomName || '').trim().toLowerCase()));
    if (partial) return partial;
  }
  return fallbackRoom || null;
}

function findMatchingTenant(rooms, unassignedUsers, userId, userName) {
  const allTenants = [];
  for (const r of rooms || []) {
    for (const u of r.occupants || []) {
      allTenants.push({ ...u, roomName: r.roomName || u.roomName || '' });
    }
  }
  for (const u of unassignedUsers || []) {
    allTenants.push({ ...u, roomName: '' });
  }

  const idStr = String(userId ?? '').trim();
  if (idStr) {
    const byId = allTenants.find((u) => u.uid === idStr);
    if (byId) return byId;
  }
  const nameStr = String(userName ?? '').trim().toLowerCase();
  if (nameStr) {
    const exact = allTenants.find((u) => String(u.fullName || '').trim().toLowerCase() === nameStr);
    if (exact) return exact;
    return allTenants.find((u) => String(u.fullName || '').trim().toLowerCase().includes(nameStr)) || null;
  }
  return null;
}

function normalizeProposedNotification(parsed, { rooms = [], unassignedUsers = [], focusedRoom = null } = {}) {
  const raw = parsed?.notification && typeof parsed.notification === 'object'
    ? parsed.notification
    : parsed;
  if (!raw || typeof raw !== 'object') return null;

  const title = String(raw.title ?? '').trim().slice(0, 140);
  const message = String(raw.message ?? raw.content ?? '').trim().slice(0, 2000);
  if (!title || !message) return null;

  const rawCategory = String(raw.category ?? 'general').trim().toLowerCase();
  const category = ['rent', 'maintenance', 'general'].includes(rawCategory) ? rawCategory : 'general';

  let rawScope = String(raw.targetScope ?? 'all').trim().toLowerCase();
  if (!['all', 'room', 'user'].includes(rawScope)) {
    rawScope = 'all';
  }

  let targetRoomId = '';
  let targetRoomName = '';
  let targetUserId = '';
  let targetUserName = '';
  let targetLabel = 'Toàn khu trọ';

  if (rawScope === 'user') {
    const tenant = findMatchingTenant(rooms, unassignedUsers, raw.targetUserId, raw.targetUserName);
    if (tenant) {
      targetUserId = tenant.uid;
      targetUserName = tenant.fullName;
      targetLabel = tenant.roomName ? `${tenant.fullName} (${tenant.roomName})` : tenant.fullName;
    } else {
      const roomFallback = findMatchingRoom(rooms, raw.targetRoomId, raw.targetRoomName, focusedRoom);
      if (roomFallback) {
        rawScope = 'room';
        targetRoomId = roomFallback.id;
        targetRoomName = roomFallback.roomName;
        targetLabel = roomFallback.roomName;
      } else {
        rawScope = 'all';
      }
    }
  } else if (rawScope === 'room') {
    const matchedRoom = findMatchingRoom(rooms, raw.targetRoomId, raw.targetRoomName, focusedRoom);
    if (matchedRoom) {
      targetRoomId = matchedRoom.id;
      targetRoomName = matchedRoom.roomName;
      targetLabel = matchedRoom.roomName;
    } else {
      rawScope = 'all';
    }
  }

  return {
    targetScope: rawScope,
    targetRoomId,
    targetRoomName,
    targetUserId,
    targetUserName,
    targetLabel,
    category,
    title,
    message
  };
}

function extractChatReplyAndAction(rawText, user, devices, { rooms = [], unassignedUsers = [], focusedRoom = null } = {}) {
  const full = String(rawText ?? '').trim();
  const match = full.match(/<ACTION_JSON>\s*([\s\S]*?)\s*<\/ACTION_JSON>/i);
  if (!match) {
    return { reply: full, proposedAction: null, proposedDevice: null, proposedNotification: null };
  }

  let reply = full.replace(match[0], '').trim();
  let proposedAction = null;
  let proposedNotification = null;
  const roomById = new Map((rooms || []).map((r) => [r.id, r]));

  try {
    const cleanedJson = match[1]
      .replace(/^```json\s*/i, '')
      .replace(/^```\s*/i, '')
      .replace(/```$/i, '')
      .trim();
    const parsed = JSON.parse(cleanedJson);
    const actionType = String(parsed.type || 'CREATE_DEVICE').trim().toUpperCase();

    if (actionType === 'SEND_NOTIFICATION') {
      if (user?.role !== 'admin') {
        reply = reply || 'Chỉ Chủ nhà (Admin) mới có quyền soạn và gửi thông báo tới khách thuê.';
      } else {
        proposedNotification = normalizeProposedNotification(parsed, { rooms, unassignedUsers, focusedRoom });
        if (proposedNotification) {
          proposedAction = {
            type: 'SEND_NOTIFICATION',
            targetDeviceId: '',
            previousName: '',
            ownerType: 'room',
            roomId: proposedNotification.targetRoomId,
            roomName: proposedNotification.targetRoomName,
            esp32Id: '',
            notification: proposedNotification
          };
        }
      }
    } else if (actionType === 'CREATE_DEVICE') {
      const device = normalizeProposedDevice(parsed);
      if (device) {
        const matchedRoom = user?.role === 'admin'
          ? findMatchingRoom(rooms, parsed.roomId || parsed.device?.roomId, parsed.roomName || parsed.device?.roomName, focusedRoom)
          : null;
        proposedAction = {
          type: 'CREATE_DEVICE',
          targetDeviceId: '',
          previousName: '',
          ownerType: user?.role === 'admin' ? 'room' : 'personal',
          roomId: matchedRoom?.id || '',
          roomName: matchedRoom?.roomName || '',
          esp32Id: matchedRoom?.esp32Id || '',
          device
        };
      }
    } else if (actionType === 'UPDATE_DEVICE' || actionType === 'UPDATE_STATUS') {
      const requestedRoom = user?.role === 'admin'
        ? findMatchingRoom(rooms, parsed.roomId || parsed.device?.roomId, parsed.roomName || parsed.device?.roomName, focusedRoom)
        : null;
      const target = findMatchingDevice(devices, parsed.deviceId, parsed.device || parsed, requestedRoom?.id || '');
      if (!target) {
        reply = reply || 'Mình không tìm thấy vật dụng phù hợp trong danh sách hiện tại để chỉnh sửa.';
      } else {
        const merged = normalizeProposedDevice(parsed, target);
        const isTenantOnRoomAsset = user?.role !== 'admin' && target.ownerType === 'room';
        const targetRoom = roomById.get(target.roomId);

        if (isTenantOnRoomAsset) {
          const targetPrice = String(target.purchasePrice ?? '0').replace(/[^0-9]/g, '') || '0';
          const changedRootFields =
            merged.name !== target.name ||
            merged.category !== categoryKeyFromDisplay(categoryDisplayFromKey(target.category)) ||
            merged.purchasePrice !== targetPrice ||
            merged.gpioPin !== Number(target.gpioPin || 0);

          if (changedRootFields) {
            reply = `Bạn không có quyền sửa thông tin gốc của tài sản phòng "${target.name}" (chỉ Chủ nhà mới sửa được, bạn chỉ có thể báo hỏng hoặc sửa đồ cá nhân của mình).`;
          } else {
            proposedAction = {
              type: 'UPDATE_STATUS',
              targetDeviceId: target.id,
              previousName: target.name,
              ownerType: 'room',
              roomId: target.roomId || '',
              roomName: targetRoom?.roomName || '',
              esp32Id: targetRoom?.esp32Id || '',
              device: {
                name: target.name,
                category: target.category,
                categoryDisplay: categoryDisplayFromKey(target.category),
                purchasePrice: targetPrice,
                gpioPin: Number(target.gpioPin || 0),
                status: merged.status,
                note: merged.note
              }
            };
          }
        } else if (user?.role === 'admin' && target.ownerType === 'personal') {
          reply = 'Chủ nhà không được chỉnh sửa đồ cá nhân của người thuê.';
        } else if (merged) {
          proposedAction = {
            type: 'UPDATE_DEVICE',
            targetDeviceId: target.id,
            previousName: target.name,
            ownerType: target.ownerType,
            roomId: target.roomId || '',
            roomName: targetRoom?.roomName || '',
            esp32Id: targetRoom?.esp32Id || '',
            device: merged
          };
        }
      }
    } else if (actionType === 'DELETE_DEVICE') {
      const requestedRoom = user?.role === 'admin'
        ? findMatchingRoom(rooms, parsed.roomId || parsed.device?.roomId, parsed.roomName || parsed.device?.roomName, focusedRoom)
        : null;
      const target = findMatchingDevice(devices, parsed.deviceId, parsed.device || parsed, requestedRoom?.id || '');
      if (!target) {
        reply = reply || 'Mình không tìm thấy vật dụng phù hợp trong danh sách hiện tại để xóa.';
      } else if (user?.role !== 'admin' && target.ownerType === 'room') {
        reply = `Bạn không thể xóa tài sản chung của phòng "${target.name}" do chủ nhà bàn giao.`;
      } else if (user?.role === 'admin' && target.ownerType === 'personal') {
        reply = 'Chủ nhà không được xóa đồ cá nhân của người thuê.';
      } else {
        const targetPrice = String(target.purchasePrice ?? '0').replace(/[^0-9]/g, '') || '0';
        const targetRoom = roomById.get(target.roomId);
        proposedAction = {
          type: 'DELETE_DEVICE',
          targetDeviceId: target.id,
          previousName: target.name,
          ownerType: target.ownerType,
          roomId: target.roomId || '',
          roomName: targetRoom?.roomName || '',
          esp32Id: targetRoom?.esp32Id || '',
          device: {
            name: target.name,
            category: target.category,
            categoryDisplay: categoryDisplayFromKey(target.category),
            purchasePrice: targetPrice,
            gpioPin: Number(target.gpioPin || 0),
            status: target.status === 'broken' ? 'broken' : 'active',
            note: target.note || ''
          }
        };
      }
    }
  } catch {
    proposedAction = null;
    proposedNotification = null;
  }

  const fallbackReply = proposedNotification
    ? `Mình đã soạn sẵn thông báo "${proposedNotification.title}" gửi tới ${proposedNotification.targetLabel}. Bạn kiểm tra rồi bấm Gửi nhé.`
    : proposedAction
      ? proposedAction.type === 'DELETE_DEVICE'
        ? `Mình đã chuẩn bị yêu cầu xóa "${proposedAction.device.name}". Bạn kiểm tra và xác nhận nhé.`
        : proposedAction.type === 'UPDATE_DEVICE' || proposedAction.type === 'UPDATE_STATUS'
          ? `Mình đã chuẩn bị cập nhật cho "${proposedAction.device.name}". Bạn kiểm tra và xác nhận nhé.`
          : `Mình đã chuẩn bị thông tin "${proposedAction.device.name}". Bạn kiểm tra và bấm Xác nhận thêm nhé.`
      : full;

  return {
    reply: reply || fallbackReply,
    proposedAction,
    proposedDevice: proposedAction?.type === 'CREATE_DEVICE' ? proposedAction.device : null,
    proposedNotification
  };
}

function buildTenantSystemInstruction({ user, room, compactDevices }) {
  const contextPayload = {
    user: {
      fullName: user.fullName,
      role: 'Người thuê (user)'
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

  return `Bạn là Trợ lý ảo Gọn Phòng của ứng dụng quản lý phòng trọ Gọn Phòng (Do-An-20).
Hãy trả lời tự nhiên bằng tiếng Việt dựa trên dữ liệu JSON hiện tại dưới đây (không bịa đặt thiết bị không có trong danh sách).

Khi người dùng yêu cầu THÊM, CHỈNH SỬA hoặc XÓA vật dụng/thiết bị, hãy trả lời ngắn gọn kèm ĐÚNG 1 khối <ACTION_JSON> ở cuối câu trả lời theo một trong 3 mẫu sau:
1) Thêm mới:
<ACTION_JSON>{"type":"CREATE_DEVICE","device":{"name":"Tên vật dụng","category":"Nội thất | Điện tử | Đồ dùng cá nhân | Khác","purchasePrice":"0","gpioPin":0,"status":"active","note":""}}</ACTION_JSON>
2) Chỉnh sửa (phải dùng đúng "id" của vật dụng trong danh sách items; chỉ sửa những trường người dùng muốn đổi, các trường khác giữ nguyên theo item gốc):
<ACTION_JSON>{"type":"UPDATE_DEVICE","deviceId":"id_vat_dung","device":{"name":"...","category":"Nội thất | Điện tử | Đồ dùng cá nhân | Khác","purchasePrice":"0","gpioPin":0,"status":"active","note":""}}</ACTION_JSON>
3) Xóa (phải dùng đúng "id" của vật dụng trong danh sách items):
<ACTION_JSON>{"type":"DELETE_DEVICE","deviceId":"id_vat_dung"}</ACTION_JSON>

Quy ước & Phân quyền:
- Với người thuê (user): chỉ được Sửa/Xóa đồ có ownerTypeKey="personal". Với tài sản chung của phòng (ownerTypeKey="room"), user KHÔNG được xóa hay sửa tên/giá/GPIO, chỉ có thể đổi status ("broken"/"active") và note để báo hỏng.
- Nếu không nói giá khi thêm mới -> purchasePrice là "0" (chỉ ghi số VNĐ, vd "350000" cho 350k).
- Nếu không nói chân GPIO khi thêm mới -> gpioPin là 0 (chỉ đồ Điện tử mới có gpioPin > 0).
- Nếu câu hỏi chỉ là hỏi đáp bình thường hoặc không tìm thấy vật dụng -> KHÔNG xuất thẻ <ACTION_JSON>.

Dữ liệu hiện tại:
${JSON.stringify(contextPayload)}`;
}

function buildAdminSystemInstruction({ user, focusedRoom, rooms, unassignedUsers, compactDevices }) {
  const compactRooms = (rooms || []).map((r) => {
    const roomDevices = compactDevices.filter((d) => d.roomId === r.id);
    const roomTenants = (r.occupants || []).map((u) => ({
      uid: u.uid,
      fullName: u.fullName,
      phone: u.phone || '',
      userCode: u.userCode || ''
    }));
    return {
      id: r.id,
      roomName: r.roomName,
      floor: r.floor || '',
      price: Number(r.price || 0),
      capacity: Number(r.capacity || 2),
      status: r.status,
      esp32Id: r.esp32Id || 'Chưa gắn',
      occupantCount: roomTenants.length,
      occupants: roomTenants,
      totalRoomAssets: roomDevices.length,
      brokenCount: roomDevices.filter((d) => d.status === 'Hỏng').length,
      onCount: roomDevices.filter((d) => d.isOn).length,
      smartTelemetry: r.smartStatus
        ? {
            online: r.smartStatus.online,
            mode: r.smartStatus.mode,
            brightness: r.smartStatus.brightness,
            presenceDetected: r.smartStatus.presenceDetected,
            ldrInDoorPercent: r.smartStatus.ldrInDoorPercent,
            ldrOutDoorPercent: r.smartStatus.ldrOutDoorPercent
          }
        : null
    };
  });

  const compactUnassigned = (unassignedUsers || []).map((u) => ({
    uid: u.uid,
    fullName: u.fullName,
    phone: u.phone || '',
    userCode: u.userCode || ''
  }));

  const contextPayload = {
    user: {
      fullName: user.fullName,
      role: 'Chủ nhà (admin)'
    },
    focusedRoom: focusedRoom
      ? { id: focusedRoom.id, roomName: focusedRoom.roomName, floor: focusedRoom.floor || '', price: Number(focusedRoom.price || 0) }
      : null,
    totalRooms: compactRooms.length,
    rooms: compactRooms,
    unassignedTenants: compactUnassigned,
    totalRoomAssets: compactDevices.length,
    items: compactDevices
  };

  return `Bạn là Trợ lý AI Chủ nhà (Admin) của ứng dụng quản lý khu trọ Gọn Phòng (Do-An-20).
Hãy trả lời chính xác, súc tích bằng tiếng Việt dựa trên dữ liệu JSON toàn khu trọ dưới đây (tuyệt đối không bịa đặt phòng, người thuê hay thiết bị không có trong danh sách; lưu ý dữ liệu chỉ chứa tài sản chung của phòng, không có đồ cá nhân của khách thuê).

Khi Chủ nhà yêu cầu SOẠN THÔNG BÁO cho khách thuê, hoặc THÊM / SỬA / XÓA tài sản chung của phòng, hãy trả lời ngắn gọn kèm ĐÚNG 1 khối <ACTION_JSON> ở cuối câu trả lời theo một trong 4 mẫu sau:
1) Soạn / Gửi thông báo cho khách thuê:
<ACTION_JSON>{"type":"SEND_NOTIFICATION","notification":{"targetScope":"all | room | user","targetRoomId":"","targetRoomName":"","targetUserId":"","targetUserName":"","category":"rent | maintenance | general","title":"Tiêu đề ngắn gọn","message":"Nội dung thông báo lịch sự, rõ ràng, có số liệu thật nếu có"}}</ACTION_JSON>
2) Thêm tài sản chung cho phòng (nêu rõ roomId/roomName lấy từ rooms hoặc focusedRoom):
<ACTION_JSON>{"type":"CREATE_DEVICE","roomId":"id_phong","roomName":"Tên phòng","device":{"name":"Tên vật dụng","category":"Nội thất | Điện tử | Đồ dùng cá nhân | Khác","purchasePrice":"0","gpioPin":0,"status":"active","note":""}}</ACTION_JSON>
3) Chỉnh sửa tài sản chung (phải dùng đúng "id" của vật dụng trong items):
<ACTION_JSON>{"type":"UPDATE_DEVICE","deviceId":"id_vat_dung","device":{"name":"...","category":"Nội thất | Điện tử | Đồ dùng cá nhân | Khác","purchasePrice":"0","gpioPin":0,"status":"active","note":""}}</ACTION_JSON>
4) Xóa tài sản chung (phải dùng đúng "id" của vật dụng trong items):
<ACTION_JSON>{"type":"DELETE_DEVICE","deviceId":"id_vat_dung"}</ACTION_JSON>

Quy ước:
- Với SEND_NOTIFICATION:
  - Gửi toàn khu trọ -> targetScope="all".
  - Gửi 1 phòng -> targetScope="room", điền đúng targetRoomId và targetRoomName từ danh sách rooms (nếu đang có focusedRoom và chủ nhà không nói phòng khác thì dùng focusedRoom).
  - Gửi 1 khách thuê cụ thể -> targetScope="user", điền đúng targetUserId (uid) và targetUserName từ occupants hoặc unassignedTenants.
  - category là "rent" (nhắc tiền phòng/điện nước), "maintenance" (sửa chữa/bảo trì/đồ hỏng), hoặc "general" (thông báo chung).
- Với CREATE_DEVICE: nếu không nói giá -> purchasePrice là "0"; nếu không nói GPIO -> gpioPin là 0.
- Nếu chỉ là câu hỏi tổng hợp/thống kê/tra cứu bình thường -> KHÔNG xuất thẻ <ACTION_JSON>.

Dữ liệu hiện tại toàn khu trọ:
${JSON.stringify(contextPayload)}`;
}

/**
 * Context-injected Q&A assistant scoped strictly to RBAC rules:
 * - user: their room + own personal items + shared room items
 * - admin: all rooms, occupants/unassigned tenants, and room-owned assets (never personal items)
 */
export async function chatWithRoomContext(
  { user, room, rooms = [], unassignedUsers = [], devices, message, history = [] },
  fetchImpl = fetch
) {
  const question = String(message ?? '').trim();
  if (!question) {
    const err = new Error('Vui lòng nhập câu hỏi cho trợ lý AI.');
    err.statusCode = 400;
    err.code = 'EMPTY_MESSAGE';
    throw err;
  }

  const roomById = new Map((rooms || []).map((r) => [r.id, r]));

  // Strip imageBase64 to keep context compact & within free-tier token limits
  const compactDevices = (devices || []).map((d) => ({
    id: d.id,
    roomId: d.roomId || '',
    roomName: roomById.get(d.roomId)?.roomName || (room && room.id === d.roomId ? room.roomName : ''),
    name: d.name,
    category: d.category,
    ownerType: d.ownerType === 'room' ? 'Tài sản phòng' : 'Đồ cá nhân',
    ownerTypeKey: d.ownerType === 'room' ? 'room' : 'personal',
    status: d.status === 'broken' ? 'Hỏng' : 'Hoạt động',
    isOn: Boolean(d.isOn),
    gpioPin: Number(d.gpioPin || 0),
    purchasePrice: Number(String(d.purchasePrice || '0').replace(/[^0-9]/g, '') || 0),
    note: d.note || ''
  }));

  const isAdmin = user?.role === 'admin';
  const systemInstruction = isAdmin
    ? buildAdminSystemInstruction({ user, focusedRoom: room, rooms, unassignedUsers, compactDevices })
    : buildTenantSystemInstruction({ user, room, compactDevices });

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

  const { reply, proposedAction, proposedDevice, proposedNotification } = extractChatReplyAndAction(
    outcome.value,
    user,
    devices,
    { rooms, unassignedUsers, focusedRoom: room }
  );

  return {
    providerId: outcome.providerId,
    providerName: outcome.providerName,
    model: outcome.model,
    reply,
    proposedAction,
    proposedDevice,
    proposedNotification
  };
}
