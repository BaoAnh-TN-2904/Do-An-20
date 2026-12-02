import test from 'node:test';
import assert from 'node:assert/strict';
import http from 'node:http';
import { createDatabase } from '../src/db/database.js';
import { createApp } from '../src/app.js';
import { analyzeItemImage, chatWithRoomContext } from '../src/services/aiService.js';

const SEED = {
  adminEmail: 'admin@doan20.local',
  adminPassword: '123456',
  adminName: 'Chủ nhà Test',
  userEmail: 'user@doan20.local',
  userPassword: '123456',
  userName: 'Người thuê Test',
  userPhone: '0900000000'
};

function startTestServer() {
  const db = createDatabase(':memory:', SEED);
  const app = createApp({ db, jwtSecret: 'test_secret' });
  const server = http.createServer(app);
  return new Promise((resolve) => {
    server.listen(0, '127.0.0.1', () => {
      const { port } = server.address();
      resolve({
        db,
        server,
        baseUrl: `http://127.0.0.1:${port}`
      });
    });
  });
}

async function api(baseUrl, path, { method = 'GET', token = '', body = null } = {}) {
  const headers = { 'Content-Type': 'application/json' };
  if (token) headers.Authorization = `Bearer ${token}`;
  const res = await fetch(`${baseUrl}${path}`, {
    method,
    headers,
    body: body ? JSON.stringify(body) : undefined
  });
  const data = await res.json().catch(() => ({}));
  return { status: res.status, data };
}

test('2-Role RBAC, Room Model, GPIO Collision & Privacy Boundaries', async () => {
  const ctx = await startTestServer();
  try {
    // 1. Login admin & seed user
    const adminLogin = await api(ctx.baseUrl, '/api/auth/login', {
      method: 'POST',
      body: { email: SEED.adminEmail, password: SEED.adminPassword }
    });
    assert.equal(adminLogin.status, 200);
    assert.equal(adminLogin.data.user.role, 'admin');
    const adminToken = adminLogin.data.token;

    const userLogin = await api(ctx.baseUrl, '/api/auth/login', {
      method: 'POST',
      body: { email: SEED.userEmail, password: SEED.userPassword }
    });
    assert.equal(userLogin.status, 200);
    assert.equal(userLogin.data.user.role, 'user');
    assert.equal(userLogin.data.user.roomId, 'room-101');
    const userToken = userLogin.data.token;

    // 2. Register new tenant — must always be role='user' and roomId=''
    const reg = await api(ctx.baseUrl, '/api/auth/register', {
      method: 'POST',
      body: {
        fullName: 'Khách Mới',
        email: 'newtenant@doan20.local',
        password: 'password123',
        role: 'admin',
        roomId: 'room-101'
      }
    });
    assert.equal(reg.status, 201);
    assert.equal(reg.data.user.role, 'user');
    assert.equal(reg.data.user.roomId, '');

    const tenant2Login = await api(ctx.baseUrl, '/api/auth/login', {
      method: 'POST',
      body: { email: 'newtenant@doan20.local', password: 'password123' }
    });
    const tenant2Token = tenant2Login.data.token;

    // 3. Privilege escalation blocked on /api/auth/me and /api/rooms
    const escalate = await api(ctx.baseUrl, '/api/auth/me', {
      method: 'PATCH',
      token: tenant2Token,
      body: { fullName: 'Hacker', role: 'admin' }
    });
    assert.equal(escalate.status, 403);

    const userRoomsAttempt = await api(ctx.baseUrl, '/api/rooms', { token: userToken });
    assert.equal(userRoomsAttempt.status, 403);

    // 4. Tenant joins room using roomCode P102
    const joinRes = await api(ctx.baseUrl, '/api/auth/join-room', {
      method: 'POST',
      token: tenant2Token,
      body: { roomCode: 'P102' }
    });
    assert.equal(joinRes.status, 200);
    assert.equal(joinRes.data.user.roomId, 'room-102');

    // 5. Privacy boundary: Admin must NOT see tenant personal items
    const adminRooms = await api(ctx.baseUrl, '/api/rooms/room-101', { token: adminToken });
    assert.equal(adminRooms.status, 200);
    assert.ok(adminRooms.data.devices.every((d) => d.ownerType === 'room'));
    assert.ok(!adminRooms.data.devices.some((d) => d.name === 'Laptop làm việc'));

    const adminDevices = await api(ctx.baseUrl, '/api/devices', { token: adminToken });
    assert.equal(adminDevices.status, 200);
    assert.ok(adminDevices.data.devices.every((d) => d.ownerType === 'room'));

    // 6. User sees shared room-101 devices + own personal item
    const userDevices = await api(ctx.baseUrl, '/api/devices', { token: userToken });
    assert.equal(userDevices.status, 200);
    const sharedLamp = userDevices.data.devices.find((d) => d.ownerType === 'room' && d.gpioPin === 14);
    assert.ok(sharedLamp);

    // User can toggle & report broken on shared room device, but CANNOT edit or delete it
    const toggleShared = await api(ctx.baseUrl, `/api/devices/${sharedLamp.id}/toggle`, {
      method: 'PATCH',
      token: userToken,
      body: { isOn: true }
    });
    assert.equal(toggleShared.status, 200);
    assert.equal(toggleShared.data.device.isOn, true);

    const reportBroken = await api(ctx.baseUrl, `/api/devices/${sharedLamp.id}/status`, {
      method: 'PATCH',
      token: userToken,
      body: { status: 'broken', note: 'Bóng đèn nhấp nháy' }
    });
    assert.equal(reportBroken.status, 200);
    assert.equal(reportBroken.data.device.status, 'broken');

    const editSharedDenied = await api(ctx.baseUrl, `/api/devices/${sharedLamp.id}`, {
      method: 'PUT',
      token: userToken,
      body: { name: 'Đèn đổi tên trái phép' }
    });
    assert.equal(editSharedDenied.status, 403);

    const deleteSharedDenied = await api(ctx.baseUrl, `/api/devices/${sharedLamp.id}`, {
      method: 'DELETE',
      token: userToken
    });
    assert.equal(deleteSharedDenied.status, 403);

    // 7. GPIO collision check across room + personal in same room
    const dupGpio = await api(ctx.baseUrl, '/api/devices', {
      method: 'POST',
      token: userToken,
      body: { name: 'Quạt cá nhân', category: 'Điện tử', gpioPin: 14 }
    });
    assert.equal(dupGpio.status, 409);

    const validPersonal = await api(ctx.baseUrl, '/api/devices', {
      method: 'POST',
      token: userToken,
      body: { name: 'Quạt cá nhân', category: 'Điện tử', gpioPin: 15 }
    });
    assert.equal(validPersonal.status, 201);
    assert.equal(validPersonal.data.device.ownerType, 'personal');

    // Admin CANNOT mutate/delete personal item
    const adminDeletePersonal = await api(ctx.baseUrl, `/api/devices/${validPersonal.data.device.id}`, {
      method: 'DELETE',
      token: adminToken
    });
    assert.equal(adminDeletePersonal.status, 403);

    // 8. Admin turn-off-all room shared devices
    const turnOffRes = await api(ctx.baseUrl, '/api/rooms/room-101/turn-off-all', {
      method: 'POST',
      token: adminToken
    });
    assert.equal(turnOffRes.status, 200);
    assert.equal(turnOffRes.data.turnedOffCount, 1);

    // 9. AI status endpoint (admin-only, masks keys)
    const aiStatusDenied = await api(ctx.baseUrl, '/api/ai/status', { token: userToken });
    assert.equal(aiStatusDenied.status, 403);

    const aiStatus = await api(ctx.baseUrl, '/api/ai/status', { token: adminToken });
    assert.equal(aiStatus.status, 200);
    assert.equal(aiStatus.data.configFile, '.env.ai');
    assert.equal(aiStatus.data.providers.length, 3);
    assert.ok(!('apiKey' in aiStatus.data.providers[0]));
  } finally {
    ctx.server.close();
    ctx.db.close();
  }
});

test('AI Service fallback and JSON extraction with mocked fetch', async () => {
  process.env.AI_PRIMARY_ENABLED = 'true';
  process.env.AI_PRIMARY_API_KEY = 'fake-primary-key';
  process.env.AI_FALLBACK_ENABLED = 'true';
  process.env.AI_FALLBACK_API_KEY = 'fake-fallback-key';

  let calls = 0;
  const mockFetch = async (url) => {
    calls++;
    if (calls === 1) {
      assert.ok(url.includes('generativelanguage.googleapis.com'));
      return new Response(JSON.stringify({ error: { message: 'Quota exceeded' } }), { status: 429 });
    }
    assert.ok(url.includes('openrouter.ai'));
    return new Response(
      JSON.stringify({
        choices: [
          {
            message: {
              content: '```json\n{"name":"Quạt đứng Senko","category":"Điện tử","note":"Quạt cây 3 cánh màu trắng","isElectronic":true}\n```'
            }
          }
        ]
      }),
      { status: 200 }
    );
  };

  try {
    const out = await analyzeItemImage('data:image/jpeg;base64,/9j/4AAQ', mockFetch);
    assert.equal(out.providerId, 'fallback');
    assert.equal(out.result.name, 'Quạt đứng Senko');
    assert.equal(out.result.category, 'Điện tử');
    assert.equal(out.result.isElectronic, true);
  } finally {
    delete process.env.AI_PRIMARY_ENABLED;
    delete process.env.AI_PRIMARY_API_KEY;
    delete process.env.AI_FALLBACK_ENABLED;
    delete process.env.AI_FALLBACK_API_KEY;
  }
});

test('AI Chat injects compact room/device context without imageBase64', async () => {
  process.env.AI_PRIMARY_ENABLED = 'true';
  process.env.AI_PRIMARY_API_KEY = 'fake-primary-key';

  let capturedBody = null;
  const mockFetch = async (_url, init) => {
    capturedBody = JSON.parse(init.body);
    return new Response(
      JSON.stringify({
        candidates: [
          {
            content: {
              parts: [{ text: 'Phòng 101 hiện có Đèn trần đang bật.' }]
            }
          }
        ]
      }),
      { status: 200 }
    );
  };

  try {
    const out = await chatWithRoomContext(
      {
        user: { fullName: 'Nam', role: 'user' },
        room: { roomName: 'Phòng 101', floor: 'Tầng 1', price: 2800000, capacity: 2, status: 'occupied', esp32Id: 'E2F398' },
        devices: [
          { name: 'Đèn trần', category: 'electronics', ownerType: 'room', status: 'active', isOn: true, gpioPin: 14, purchasePrice: '350000', imageBase64: 'SHOULD_BE_STRIPPED' }
        ],
        message: 'Thiết bị nào đang bật?'
      },
      mockFetch
    );
    assert.equal(out.reply, 'Phòng 101 hiện có Đèn trần đang bật.');
    const promptText = capturedBody.contents[0].parts[0].text;
    assert.ok(promptText.includes('Phòng 101'));
    assert.ok(promptText.includes('Đèn trần'));
    assert.ok(!promptText.includes('SHOULD_BE_STRIPPED'));
    assert.equal(out.proposedDevice, null);
  } finally {
    delete process.env.AI_PRIMARY_ENABLED;
    delete process.env.AI_PRIMARY_API_KEY;
  }
});

test('AI Chat extracts CREATE_DEVICE proposedDevice from <ACTION_JSON> and strips tag from reply', async () => {
  process.env.AI_PRIMARY_ENABLED = 'true';
  process.env.AI_PRIMARY_API_KEY = 'fake-primary-key';

  const mockFetch = async () =>
    new Response(
      JSON.stringify({
        candidates: [
          {
            content: {
              parts: [
                {
                  text: 'Mình đã chuẩn bị thông tin Quạt bàn giá 350.000đ gắn chân GPIO 18.\n<ACTION_JSON>{"type":"CREATE_DEVICE","device":{"name":"Quạt bàn","category":"Điện tử","purchasePrice":"350000","gpioPin":18,"status":"active","note":"Quạt để bàn"}}</ACTION_JSON>'
                }
              ]
            }
          }
        ]
      }),
      { status: 200 }
    );

  try {
    const out = await chatWithRoomContext(
      {
        user: { fullName: 'Nam', role: 'user' },
        room: null,
        devices: [],
        message: 'Thêm quạt bàn 350k GPIO 18'
      },
      mockFetch
    );
    assert.equal(out.reply, 'Mình đã chuẩn bị thông tin Quạt bàn giá 350.000đ gắn chân GPIO 18.');
    assert.deepEqual(out.proposedDevice, {
      name: 'Quạt bàn',
      category: 'electronics',
      categoryDisplay: 'Điện tử',
      purchasePrice: '350000',
      gpioPin: 18,
      status: 'active',
      note: 'Quạt để bàn'
    });
  } finally {
    delete process.env.AI_PRIMARY_ENABLED;
    delete process.env.AI_PRIMARY_API_KEY;
  }
});
