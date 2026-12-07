import test from 'node:test';
import assert from 'node:assert/strict';
import http from 'node:http';
import { createDatabase } from '../src/db/database.js';
import { createApp } from '../src/app.js';
import { analyzeItemImage, chatWithRoomContext } from '../src/services/aiService.js';
import { runReminderSweep } from '../src/services/reminderScheduler.js';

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

    // 8. AI status endpoint (admin-only, masks keys)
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
    assert.equal(out.proposedAction.type, 'CREATE_DEVICE');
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

test('AI Chat handles UPDATE_DEVICE, DELETE_DEVICE, and RBAC on room assets', async () => {
  process.env.AI_PRIMARY_ENABLED = 'true';
  process.env.AI_PRIMARY_API_KEY = 'fake-primary-key';

  const tenant = { fullName: 'Nam', role: 'user' };
  const devices = [
    {
      id: 'dev-personal-1',
      name: 'Quạt bàn',
      category: 'electronics',
      ownerType: 'personal',
      status: 'active',
      isOn: false,
      gpioPin: 18,
      purchasePrice: '350000',
      note: 'Quạt cũ'
    },
    {
      id: 'dev-room-1',
      name: 'Đèn trần phòng 101',
      category: 'electronics',
      ownerType: 'room',
      status: 'active',
      isOn: false,
      gpioPin: 14,
      purchasePrice: '300000',
      note: ''
    }
  ];

  const replyWithJson = (text) => async () =>
    new Response(
      JSON.stringify({ candidates: [{ content: { parts: [{ text }] } }] }),
      { status: 200 }
    );

  try {
    // 1. Update personal item (merges existing purchasePrice/gpioPin)
    const editRes = await chatWithRoomContext(
      { user: tenant, room: null, devices, message: 'Đổi giá quạt bàn thành 420k' },
      replyWithJson('Đã chuẩn bị sửa giá.\n<ACTION_JSON>{"type":"UPDATE_DEVICE","deviceId":"dev-personal-1","device":{"purchasePrice":"420000"}}</ACTION_JSON>')
    );
    assert.equal(editRes.proposedAction.type, 'UPDATE_DEVICE');
    assert.equal(editRes.proposedAction.targetDeviceId, 'dev-personal-1');
    assert.equal(editRes.proposedAction.device.name, 'Quạt bàn');
    assert.equal(editRes.proposedAction.device.purchasePrice, '420000');
    assert.equal(editRes.proposedAction.device.gpioPin, 18);

    // 2. Delete personal item
    const delRes = await chatWithRoomContext(
      { user: tenant, room: null, devices, message: 'Xóa quạt bàn' },
      replyWithJson('Xác nhận xóa nhé.\n<ACTION_JSON>{"type":"DELETE_DEVICE","deviceId":"dev-personal-1"}</ACTION_JSON>')
    );
    assert.equal(delRes.proposedAction.type, 'DELETE_DEVICE');
    assert.equal(delRes.proposedAction.targetDeviceId, 'dev-personal-1');

    // 3. Tenant tries to delete shared room asset -> blocked
    const delRoomDenied = await chatWithRoomContext(
      { user: tenant, room: null, devices, message: 'Xóa đèn trần phòng 101' },
      replyWithJson('Ok.\n<ACTION_JSON>{"type":"DELETE_DEVICE","deviceId":"dev-room-1"}</ACTION_JSON>')
    );
    assert.equal(delRoomDenied.proposedAction, null);
    assert.ok(delRoomDenied.reply.includes('không thể xóa'));

    // 4. Tenant reports broken on shared room asset -> allowed as UPDATE_STATUS
    const reportRoomBroken = await chatWithRoomContext(
      { user: tenant, room: null, devices, message: 'Báo hỏng đèn trần' },
      replyWithJson('Đã ghi nhận.\n<ACTION_JSON>{"type":"UPDATE_DEVICE","deviceId":"dev-room-1","device":{"status":"broken","note":"Đèn nhấp nháy"}}</ACTION_JSON>')
    );
    assert.equal(reportRoomBroken.proposedAction.type, 'UPDATE_STATUS');
    assert.equal(reportRoomBroken.proposedAction.targetDeviceId, 'dev-room-1');
    assert.equal(reportRoomBroken.proposedAction.device.status, 'broken');
  } finally {
    delete process.env.AI_PRIMARY_ENABLED;
    delete process.env.AI_PRIMARY_API_KEY;
  }
});

test('Notifications API: Admin send/list/delete and Tenant scoped read state', async () => {
  const ctx = await startTestServer();
  try {
    const adminLogin = await api(ctx.baseUrl, '/api/auth/login', {
      method: 'POST',
      body: { email: SEED.adminEmail, password: SEED.adminPassword }
    });
    const adminToken = adminLogin.data.token;

    const userLogin = await api(ctx.baseUrl, '/api/auth/login', {
      method: 'POST',
      body: { email: SEED.userEmail, password: SEED.userPassword }
    });
    const user101Token = userLogin.data.token; // in room-101

    // Register second tenant in room-102
    await api(ctx.baseUrl, '/api/auth/register', {
      method: 'POST',
      body: { fullName: 'Khách P102', email: 'p102@doan20.local', password: 'password123' }
    });
    const t2Login = await api(ctx.baseUrl, '/api/auth/login', {
      method: 'POST',
      body: { email: 'p102@doan20.local', password: 'password123' }
    });
    const user102Token = t2Login.data.token;
    await api(ctx.baseUrl, '/api/auth/join-room', {
      method: 'POST',
      token: user102Token,
      body: { roomCode: 'P102' }
    });

    // Tenant cannot send notification
    const deniedSend = await api(ctx.baseUrl, '/api/notifications', {
      method: 'POST',
      token: user101Token,
      body: { targetScope: 'all', title: 'Test', message: 'Denied' }
    });
    assert.equal(deniedSend.status, 403);

    // Admin sends 1 notification to all, 1 to room-101
    const sendAll = await api(ctx.baseUrl, '/api/notifications', {
      method: 'POST',
      token: adminToken,
      body: {
        targetScope: 'all',
        category: 'general',
        title: 'Lịch bảo trì điện',
        message: 'Chiều thứ 7 bảo trì tủ điện tổng lúc 14h.'
      }
    });
    assert.equal(sendAll.status, 201);

    const sendRoom101 = await api(ctx.baseUrl, '/api/notifications', {
      method: 'POST',
      token: adminToken,
      body: {
        targetScope: 'room',
        targetRoomId: 'room-101',
        category: 'rent',
        title: 'Nhắc tiền phòng 101',
        message: 'Vui lòng đóng tiền phòng 2.800.000đ trước ngày 5.'
      }
    });
    assert.equal(sendRoom101.status, 201);

    // Tenant in room-101 sees both (unreadCount=2); Tenant in room-102 sees only 'all' (unreadCount=1)
    const list101 = await api(ctx.baseUrl, '/api/notifications', { token: user101Token });
    assert.equal(list101.status, 200);
    assert.equal(list101.data.notifications.length, 2);
    assert.equal(list101.data.unreadCount, 2);

    const list102 = await api(ctx.baseUrl, '/api/notifications', { token: user102Token });
    assert.equal(list102.status, 200);
    assert.equal(list102.data.notifications.length, 1);
    assert.equal(list102.data.unreadCount, 1);

    // Mark 1 notification as read for tenant 101
    const markOne = await api(ctx.baseUrl, `/api/notifications/${sendRoom101.data.notification.id}/read`, {
      method: 'PATCH',
      token: user101Token
    });
    assert.equal(markOne.status, 200);

    const list101After = await api(ctx.baseUrl, '/api/notifications', { token: user101Token });
    assert.equal(list101After.data.unreadCount, 1);

    // Admin sees readCount=1 on room-101 notification
    const adminList = await api(ctx.baseUrl, '/api/notifications', { token: adminToken });
    assert.equal(adminList.status, 200);
    assert.equal(adminList.data.notifications.length, 2);
    const roomNotifSummary = adminList.data.notifications.find((n) => n.id === sendRoom101.data.notification.id);
    assert.equal(roomNotifSummary.readCount, 1);
    assert.equal(roomNotifSummary.targetLabel, 'Phòng 101');

    // Mark all read for tenant 101
    const markAll = await api(ctx.baseUrl, '/api/notifications/read-all', {
      method: 'POST',
      token: user101Token
    });
    assert.equal(markAll.status, 200);
    assert.equal(markAll.data.markedCount, 1);

    // Tenant cannot delete; Admin can recall/delete
    const deniedDel = await api(ctx.baseUrl, `/api/notifications/${sendAll.data.notification.id}`, {
      method: 'DELETE',
      token: user101Token
    });
    assert.equal(deniedDel.status, 403);

    const adminDel = await api(ctx.baseUrl, `/api/notifications/${sendAll.data.notification.id}`, {
      method: 'DELETE',
      token: adminToken
    });
    assert.equal(adminDel.status, 200);

    const list102AfterDel = await api(ctx.baseUrl, '/api/notifications', { token: user102Token });
    assert.equal(list102AfterDel.data.notifications.length, 0);
  } finally {
    ctx.server.close();
    ctx.db.close();
  }
});

test('Admin AI Chat injects property-wide context and extracts SEND_NOTIFICATION + room CREATE_DEVICE', async () => {
  process.env.AI_PRIMARY_ENABLED = 'true';
  process.env.AI_PRIMARY_API_KEY = 'fake-primary-key';

  const adminUser = { fullName: 'Chủ nhà', role: 'admin' };
  const rooms = [
    {
      id: 'room-101',
      roomName: 'Phòng 101',
      floor: 'Tầng 1',
      price: 2800000,
      capacity: 2,
      status: 'occupied',
      esp32Id: 'E2F398',
      occupants: [{ uid: 'u-1', fullName: 'Nguyễn Văn Nam', phone: '0901234567', userCode: 'ND-001' }]
    },
    {
      id: 'room-102',
      roomName: 'Phòng 102',
      floor: 'Tầng 1',
      price: 3200000,
      capacity: 3,
      status: 'empty',
      esp32Id: '',
      occupants: []
    }
  ];
  const unassignedUsers = [{ uid: 'u-2', fullName: 'Trần Thị Hoa', phone: '0911111111', userCode: 'ND-002' }];
  const devices = [
    {
      id: 'dev-101',
      roomId: 'room-101',
      name: 'Đèn trần phòng 101',
      category: 'electronics',
      ownerType: 'room',
      status: 'broken',
      isOn: false,
      gpioPin: 14,
      purchasePrice: '350000',
      note: 'Hỏng công tắc'
    }
  ];

  let capturedPrompt = '';
  const mockWithReply = (text) => async (_url, init) => {
    capturedPrompt = JSON.parse(init.body).contents[0].parts[0].text;
    return new Response(
      JSON.stringify({ candidates: [{ content: { parts: [{ text }] } }] }),
      { status: 200 }
    );
  };

  try {
    // 1. Draft notification for room-101
    const notifRes = await chatWithRoomContext(
      {
        user: adminUser,
        room: null,
        rooms,
        unassignedUsers,
        devices,
        message: 'Soạn thông báo nhắc tiền phòng cho Phòng 101'
      },
      mockWithReply(
        'Mình đã soạn thông báo nhắc tiền phòng.\n<ACTION_JSON>{"type":"SEND_NOTIFICATION","notification":{"targetScope":"room","targetRoomName":"Phòng 101","category":"rent","title":"Nhắc đóng tiền Phòng 101","message":"Chào Nam, vui lòng thanh toán tiền phòng tháng này là 2.800.000đ."}}</ACTION_JSON>'
      )
    );
    assert.ok(capturedPrompt.includes('Phòng 102'));
    assert.ok(capturedPrompt.includes('Trần Thị Hoa'));
    assert.ok(capturedPrompt.includes('Đèn trần phòng 101'));
    assert.equal(notifRes.proposedAction.type, 'SEND_NOTIFICATION');
    assert.equal(notifRes.proposedNotification.targetScope, 'room');
    assert.equal(notifRes.proposedNotification.targetRoomId, 'room-101');
    assert.equal(notifRes.proposedNotification.targetLabel, 'Phòng 101');
    assert.equal(notifRes.proposedNotification.category, 'rent');

    // 2. Room-scoped CREATE_DEVICE for admin
    const createRes = await chatWithRoomContext(
      {
        user: adminUser,
        room: rooms[1],
        rooms,
        unassignedUsers,
        devices,
        message: 'Thêm tủ lạnh 4 triệu cho Phòng 102'
      },
      mockWithReply(
        'Đã chuẩn bị thêm Tủ lạnh vào Phòng 102.\n<ACTION_JSON>{"type":"CREATE_DEVICE","roomName":"Phòng 102","device":{"name":"Tủ lạnh","category":"Điện tử","purchasePrice":"4000000","gpioPin":0,"status":"active","note":""}}</ACTION_JSON>'
      )
    );
    assert.equal(createRes.proposedAction.type, 'CREATE_DEVICE');
    assert.equal(createRes.proposedAction.ownerType, 'room');
    assert.equal(createRes.proposedAction.roomId, 'room-102');
    assert.equal(createRes.proposedAction.roomName, 'Phòng 102');
    assert.equal(createRes.proposedDevice.name, 'Tủ lạnh');
  } finally {
    delete process.env.AI_PRIMARY_ENABLED;
    delete process.env.AI_PRIMARY_API_KEY;
  }
});

test('Smart Room Command RBAC', async () => {
  const db = createDatabase(':memory:', SEED);
  const smartCommands = [];
  const smartMap = new Map([
    ['E2F398', { esp32Id: 'E2F398', online: true, mode: 'Manual', brightness: 60 }]
  ]);

  const mockMqttSync = {
    publishSmartCommand(esp32Id, cmd) {
      smartCommands.push({ esp32Id, cmd });
      const prev = smartMap.get(esp32Id) || { esp32Id, online: true, mode: 'Manual', brightness: 60 };
      const next = {
        ...prev,
        ...(cmd.mode ? { mode: cmd.mode } : {}),
        ...(cmd.brightness !== undefined ? { brightness: cmd.brightness } : {}),
        ...(cmd.power !== undefined ? { mode: 'Manual', brightness: cmd.power ? 60 : 0 } : {})
      };
      smartMap.set(esp32Id, next);
      return true;
    },
    getSmartStatus(esp32Id) {
      return smartMap.get(esp32Id) || null;
    }
  };

  const app = createApp({ db, jwtSecret: 'test_secret', mqttSync: mockMqttSync });
  const server = http.createServer(app);
  await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
  const baseUrl = `http://127.0.0.1:${server.address().port}`;

  try {
    const adminLogin = await api(baseUrl, '/api/auth/login', {
      method: 'POST',
      body: { email: SEED.adminEmail, password: SEED.adminPassword }
    });
    const adminToken = adminLogin.data.token;

    const userLogin = await api(baseUrl, '/api/auth/login', {
      method: 'POST',
      body: { email: SEED.userEmail, password: SEED.userPassword }
    });
    const user101Token = userLogin.data.token;

    // Attach ESP32 E2F398 to room-101
    await api(baseUrl, '/api/rooms/room-101', {
      method: 'PUT',
      token: adminToken,
      body: { esp32Id: 'E2F398' }
    });

    // Smart cmd: Tenant in room-101 allowed, Admin allowed, Tenant in room-102 denied
    const tenantSmartCmd = await api(baseUrl, '/api/rooms/room-101/smart-cmd', {
      method: 'POST',
      token: user101Token,
      body: { mode: 'auto2', targetLightPercent: 75, noPresenceOffSeconds: 30, noPresenceOffEnabled: true }
    });
    assert.equal(tenantSmartCmd.status, 200);
    assert.equal(tenantSmartCmd.data.smartStatus.mode, 'auto2');

    const deniedSmartCmd = await api(baseUrl, '/api/rooms/room-102/smart-cmd', {
      method: 'POST',
      token: user101Token,
      body: { mode: 'manual', brightness: 50 }
    });
    assert.equal(deniedSmartCmd.status, 403);
  } finally {
    server.close();
    db.close();
  }
});

test('Chat (1-1 Admin/User, Room Group, Contacts Privacy, Moderation) & Announcements', async () => {
  const ctx = await startTestServer();
  try {
    const adminLogin = await api(ctx.baseUrl, '/api/auth/login', {
      method: 'POST',
      body: { email: SEED.adminEmail, password: SEED.adminPassword }
    });
    const adminToken = adminLogin.data.token;
    const adminUid = adminLogin.data.user.uid;

    const user101Login = await api(ctx.baseUrl, '/api/auth/login', {
      method: 'POST',
      body: { email: SEED.userEmail, password: SEED.userPassword }
    });
    const user101Token = user101Login.data.token;
    const user101Uid = user101Login.data.user.uid;

    // Create a second tenant in room-102
    const createTenant2 = await api(ctx.baseUrl, '/api/users', {
      method: 'POST',
      token: adminToken,
      body: {
        fullName: 'Cư dân 102',
        email: 'tenant102@doan20.local',
        password: 'password123',
        phone: '0911222333',
        roomId: 'room-102'
      }
    });
    assert.equal(createTenant2.status, 201);
    const tenant2Uid = createTenant2.data.user.uid;
    const tenant2Login = await api(ctx.baseUrl, '/api/auth/login', {
      method: 'POST',
      body: { email: 'tenant102@doan20.local', password: 'password123' }
    });
    const tenant2Token = tenant2Login.data.token;

    // 1. Admin announcement with optional imageBase64; user cannot post/delete
    const userPostNotif = await api(ctx.baseUrl, '/api/notifications', {
      method: 'POST',
      token: user101Token,
      body: { title: 'Fake', message: 'Không hợp lệ' }
    });
    assert.equal(userPostNotif.status, 403);

    const adminNotif = await api(ctx.baseUrl, '/api/notifications', {
      method: 'POST',
      token: adminToken,
      body: {
        targetScope: 'all',
        category: 'general',
        title: 'Thông báo bảo trì',
        message: 'Sáng mai kiểm tra điện.',
        imageBase64: 'data:image/jpeg;base64,/9j/4AAQ'
      }
    });
    assert.equal(adminNotif.status, 201);
    assert.equal(adminNotif.data.notification.imageBase64, 'data:image/jpeg;base64,/9j/4AAQ');

    // 2. Contacts list hides email & phone
    const userContacts = await api(ctx.baseUrl, '/api/chat/contacts', { token: user101Token });
    assert.equal(userContacts.status, 200);
    const contactTenant2 = userContacts.data.contacts.find((c) => c.uid === tenant2Uid);
    assert.ok(contactTenant2);
    assert.equal(contactTenant2.roomName, 'Phòng 102');
    assert.equal(contactTenant2.email, undefined);
    assert.equal(contactTenant2.phone, undefined);

    // 3. Direct chat 1-1: user101 <-> tenant2, blocked from admin
    const directRes = await api(ctx.baseUrl, '/api/chat/conversations/direct', {
      method: 'POST',
      token: user101Token,
      body: { peerUid: tenant2Uid }
    });
    assert.equal(directRes.status, 200);
    const directId = directRes.data.conversation.id;

    const sendDirect = await api(ctx.baseUrl, `/api/chat/conversations/${directId}/messages`, {
      method: 'POST',
      token: user101Token,
      body: { text: 'Chào bạn phòng 102!' }
    });
    assert.equal(sendDirect.status, 201);
    const directMsgId = sendDirect.data.message.id;

    // Unread summary for tenant2: 1 unread message + 1 unread notification
    const unreadT2 = await api(ctx.baseUrl, '/api/chat/unread-summary', { token: tenant2Token });
    assert.equal(unreadT2.status, 200);
    assert.equal(unreadT2.data.unreadMessages, 1);
    assert.equal(unreadT2.data.unreadNotifications, 1);
    assert.equal(unreadT2.data.totalUnread, 2);

    // Admin must NOT access private 1-1 chat between two tenants
    const adminReadDirect = await api(ctx.baseUrl, `/api/chat/conversations/${directId}/messages`, {
      token: adminToken
    });
    assert.equal(adminReadDirect.status, 403);

    // Tenant2 reads direct chat -> unread messages becomes 0, cannot recall user101's message
    const t2ReadDirect = await api(ctx.baseUrl, `/api/chat/conversations/${directId}/messages`, {
      token: tenant2Token
    });
    assert.equal(t2ReadDirect.status, 200);
    assert.equal(t2ReadDirect.data.messages.length, 1);

    const t2RecallDenied = await api(ctx.baseUrl, `/api/chat/messages/${directMsgId}`, {
      method: 'DELETE',
      token: tenant2Token
    });
    assert.equal(t2RecallDenied.status, 403);

    // Sender recalls own message
    const u1RecallOk = await api(ctx.baseUrl, `/api/chat/messages/${directMsgId}`, {
      method: 'DELETE',
      token: user101Token
    });
    assert.equal(u1RecallOk.status, 200);

    // 4. Direct chat 1-1: user101 <-> admin
    const directAdminRes = await api(ctx.baseUrl, '/api/chat/conversations/direct', {
      method: 'POST',
      token: user101Token,
      body: { peerUid: adminUid }
    });
    assert.equal(directAdminRes.status, 200);
    const directAdminId = directAdminRes.data.conversation.id;
    const sendToAdmin = await api(ctx.baseUrl, `/api/chat/conversations/${directAdminId}/messages`, {
      method: 'POST',
      token: user101Token,
      body: { text: 'Anh ơi bóng đèn bị nhấp nháy', imageBase64: 'data:image/jpeg;base64,/9j/TEST' }
    });
    assert.equal(sendToAdmin.status, 201);

    // 5. Room group chat: room:room-101 accessible to user101 & admin, forbidden to tenant2
    const u1Convs = await api(ctx.baseUrl, '/api/chat/conversations', { token: user101Token });
    assert.equal(u1Convs.status, 200);
    assert.ok(u1Convs.data.conversations.some((c) => c.id === 'room:room-101'));
    assert.ok(!u1Convs.data.conversations.some((c) => c.id === 'room:room-102'));

    const t2Room101Blocked = await api(ctx.baseUrl, '/api/chat/conversations/room:room-101/messages', {
      token: tenant2Token
    });
    assert.equal(t2Room101Blocked.status, 403);

    const u1GroupMsg = await api(ctx.baseUrl, '/api/chat/conversations/room:room-101/messages', {
      method: 'POST',
      token: user101Token,
      body: { text: 'Tin nhắn trong nhóm phòng 101' }
    });
    assert.equal(u1GroupMsg.status, 201);

    // Admin can delete a message inside a room group chat
    const adminDeleteGroupMsg = await api(
      ctx.baseUrl,
      `/api/chat/messages/${u1GroupMsg.data.message.id}`,
      { method: 'DELETE', token: adminToken }
    );
    assert.equal(adminDeleteGroupMsg.status, 200);

    // Move tenant2 to room-101 -> automatically gains access to room:room-101 and loses room:room-102
    const moveRes = await api(ctx.baseUrl, '/api/rooms/room-101/assign-user', {
      method: 'POST',
      token: adminToken,
      body: { userId: tenant2Uid }
    });
    assert.equal(moveRes.status, 200);

    const t2Room101Allowed = await api(ctx.baseUrl, '/api/chat/conversations/room:room-101/messages', {
      token: tenant2Token
    });
    assert.equal(t2Room101Allowed.status, 200);
    assert.equal(t2Room101Allowed.data.messages[0].isDeleted, true);

    const t2Room102Blocked = await api(ctx.baseUrl, '/api/chat/conversations/room:room-102/messages', {
      token: tenant2Token
    });
    assert.equal(t2Room102Blocked.status, 403);
    assert.ok(user101Uid);
  } finally {
    ctx.server.close();
    ctx.db.close();
  }
});

test('Monthly Rent Checklist RBAC, Admin edits & Due Rent Notifications', async () => {
  const ctx = await startTestServer();
  try {
    const adminLogin = await api(ctx.baseUrl, '/api/auth/login', {
      method: 'POST',
      body: { email: SEED.adminEmail, password: SEED.adminPassword }
    });
    const adminToken = adminLogin.data.token;

    const userLogin = await api(ctx.baseUrl, '/api/auth/login', {
      method: 'POST',
      body: { email: SEED.userEmail, password: SEED.userPassword }
    });
    const userToken = userLogin.data.token;

    // 1. Admin GET /api/rent auto-generates checklist for occupied room-101 (skips empty room-102)
    const adminList = await api(ctx.baseUrl, '/api/rent', { token: adminToken });
    assert.equal(adminList.status, 200);
    assert.equal(adminList.data.items.length, 1);
    const rentItem = adminList.data.items[0];
    assert.equal(rentItem.roomId, 'room-101');
    assert.equal(rentItem.amount, 2800000);
    assert.equal(rentItem.isPaid, false);

    // 2. Tenant can view own room rent checklist, CANNOT modify or generate or remind
    const userList = await api(ctx.baseUrl, '/api/rent', { token: userToken });
    assert.equal(userList.status, 200);
    assert.equal(userList.data.items.length, 1);
    assert.equal(userList.data.items[0].id, rentItem.id);

    const userEditAttempt = await api(ctx.baseUrl, `/api/rent/${rentItem.id}`, {
      method: 'PUT',
      token: userToken,
      body: { isPaid: true }
    });
    assert.equal(userEditAttempt.status, 403);

    const userGenerateAttempt = await api(ctx.baseUrl, '/api/rent/generate', {
      method: 'POST',
      token: userToken,
      body: { monthKey: '2026-12' }
    });
    assert.equal(userGenerateAttempt.status, 403);

    const userRemindAttempt = await api(ctx.baseUrl, `/api/rent/${rentItem.id}/remind`, {
      method: 'POST',
      token: userToken
    });
    assert.equal(userRemindAttempt.status, 403);

    // 3. Scheduler triggers due rent notification when now reaches dueDate (and deduplicates)
    const sweep1 = runReminderSweep(ctx.db, null, rentItem.dueDate + 1000);
    assert.equal(sweep1.rentRemindersSent, 1);
    const sweep2 = runReminderSweep(ctx.db, null, rentItem.dueDate + 2000);
    assert.equal(sweep2.rentRemindersSent, 0);

    const userNotifs = await api(ctx.baseUrl, '/api/notifications', { token: userToken });
    assert.equal(userNotifs.status, 200);
    assert.ok(userNotifs.data.notifications.some((n) => n.category === 'rent' && n.targetRoomId === 'room-101'));

    // 4. Admin updates amount, note, and marks paid
    const adminUpdate = await api(ctx.baseUrl, `/api/rent/${rentItem.id}`, {
      method: 'PUT',
      token: adminToken,
      body: { amount: 2950000, isPaid: true, note: 'Đã chuyển khoản' }
    });
    assert.equal(adminUpdate.status, 200);
    assert.equal(adminUpdate.data.item.amount, 2950000);
    assert.equal(adminUpdate.data.item.isPaid, true);
    assert.equal(adminUpdate.data.item.note, 'Đã chuyển khoản');
    assert.ok(adminUpdate.data.item.paidAt > 0);
  } finally {
    ctx.server.close();
    ctx.db.close();
  }
});

test('Periodic Device Inspection Checklist (3m electronics / 6m normal) & Room RBAC', async () => {
  const ctx = await startTestServer();
  try {
    const adminLogin = await api(ctx.baseUrl, '/api/auth/login', {
      method: 'POST',
      body: { email: SEED.adminEmail, password: SEED.adminPassword }
    });
    const adminToken = adminLogin.data.token;

    const user101Login = await api(ctx.baseUrl, '/api/auth/login', {
      method: 'POST',
      body: { email: SEED.userEmail, password: SEED.userPassword }
    });
    const user101Token = user101Login.data.token;

    // Create a second tenant in room-102
    const createTenant2 = await api(ctx.baseUrl, '/api/users', {
      method: 'POST',
      token: adminToken,
      body: { fullName: 'Khách 102', email: 'tenant102@doan20.local', password: 'password123', roomId: 'room-102' }
    });
    assert.equal(createTenant2.status, 201);
    const t2Login = await api(ctx.baseUrl, '/api/auth/login', {
      method: 'POST',
      body: { email: 'tenant102@doan20.local', password: 'password123' }
    });
    const tenant2Token = t2Login.data.token;

    // Admin adds a shared asset in room-102 without purchaseDate -> defaults to today
    const room102Fan = await api(ctx.baseUrl, '/api/devices', {
      method: 'POST',
      token: adminToken,
      body: { roomId: 'room-102', name: 'Quạt trần 102', category: 'Điện tử', gpioPin: 15 }
    });
    assert.equal(room102Fan.status, 201);
    assert.ok(Number(room102Fan.data.device.purchaseDate) > 0);
    assert.equal(room102Fan.data.device.effectiveCycleMonths, 3);

    // Verify default cycles on room-101 checklist: electronics=3m, furniture/personal=6m
    const userChecklist = await api(ctx.baseUrl, '/api/devices/inspections/checklist', { token: user101Token });
    assert.equal(userChecklist.status, 200);
    const lamp = userChecklist.data.items.find((d) => d.name === 'Đèn trần phòng 101');
    const bed = userChecklist.data.items.find((d) => d.name === 'Giường gỗ 1m6');
    const laptop = userChecklist.data.items.find((d) => d.name === 'Laptop làm việc');
    assert.equal(lamp.effectiveCycleMonths, 3);
    assert.equal(bed.effectiveCycleMonths, 6);
    assert.equal(laptop.effectiveCycleMonths, 6);

    // User101 CAN inspect shared asset in their own room (room-101) and own personal item
    const inspectRoomAsset = await api(ctx.baseUrl, `/api/devices/${lamp.id}/inspect`, {
      method: 'POST',
      token: user101Token,
      body: { resultStatus: 'active', note: 'Đèn sáng ổn định' }
    });
    assert.equal(inspectRoomAsset.status, 201);
    assert.equal(inspectRoomAsset.data.device.lastCheckNote, 'Đèn sáng ổn định');
    assert.ok(inspectRoomAsset.data.device.nextCheckAt > inspectRoomAsset.data.device.lastCheckedAt);

    // User101 CANNOT inspect room-102's device
    const crossRoomInspect = await api(ctx.baseUrl, `/api/devices/${room102Fan.data.device.id}/inspect`, {
      method: 'POST',
      token: user101Token,
      body: { resultStatus: 'active', note: 'Lén kiểm tra' }
    });
    assert.equal(crossRoomInspect.status, 403);

    // Tenant2 CAN inspect room-102's fan, Admin CAN inspect room assets across all rooms
    const adminInspect102 = await api(ctx.baseUrl, `/api/devices/${room102Fan.data.device.id}/inspect`, {
      method: 'POST',
      token: adminToken,
      body: { resultStatus: 'broken', note: 'Cần thay tụ quạt' }
    });
    assert.equal(adminInspect102.status, 201);
    assert.equal(adminInspect102.data.device.status, 'broken');

    // Admin CANNOT inspect user101's personal laptop
    const adminPersonalInspect = await api(ctx.baseUrl, `/api/devices/${laptop.id}/inspect`, {
      method: 'POST',
      token: adminToken,
      body: { resultStatus: 'active' }
    });
    assert.equal(adminPersonalInspect.status, 403);

    // Inspection history recorded & scheduler sends maintenance alert when due
    const historyRes = await api(ctx.baseUrl, `/api/devices/${room102Fan.data.device.id}/inspections`, {
      token: tenant2Token
    });
    assert.equal(historyRes.status, 200);
    assert.equal(historyRes.data.history.length, 1);

    const sweep = runReminderSweep(ctx.db, null, adminInspect102.data.device.nextCheckAt + 1000);
    assert.ok(sweep.inspectionRemindersSent >= 1);
    const t2Notifs = await api(ctx.baseUrl, '/api/notifications', { token: tenant2Token });
    assert.ok(t2Notifs.data.notifications.some((n) => n.category === 'maintenance' && n.title.includes('Quạt trần 102')));
  } finally {
    ctx.server.close();
    ctx.db.close();
  }
});
