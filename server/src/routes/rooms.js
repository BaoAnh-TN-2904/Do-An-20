import crypto from 'node:crypto';
import express from 'express';
import bcrypt from 'bcryptjs';
import {
  isValidEsp32Code,
  mapDeviceRow,
  mapRoomRow,
  mapUserRow,
  normalizeEsp32Id,
  syncRoomOccupancyStatus
} from '../db/database.js';

const EMAIL_REGEX = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;
const VALID_ROOM_STATUSES = new Set(['empty', 'occupied', 'maintenance']);

function buildRoomSummary(db, roomRow) {
  const room = mapRoomRow(roomRow);
  const occupants = db.prepare(`
    SELECT uid, fullName, email, phone, role, roomId, moveInDate, userCode, createdAt
    FROM users
    WHERE roomId = ? AND role = 'user'
    ORDER BY fullName ASC
  `).all(room.id).map((u) => mapUserRow({ ...u, roomName: room.roomName, esp32Id: room.esp32Id }));

  // STRICT RBAC: Admin summary counts ONLY room-owned assets (ownerType='room'), never personal items
  const stats = db.prepare(`
    SELECT
      COUNT(*) AS totalDevices,
      SUM(CASE WHEN status = 'active' THEN 1 ELSE 0 END) AS activeDevices,
      SUM(CASE WHEN status = 'broken' THEN 1 ELSE 0 END) AS brokenDevices,
      SUM(CASE WHEN isOn = 1 THEN 1 ELSE 0 END) AS onDevices
    FROM devices
    WHERE roomId = ? AND ownerType = 'room'
  `).get(room.id);

  return {
    ...room,
    occupantCount: occupants.length,
    totalDevices: Number(stats?.totalDevices || 0),
    activeDevices: Number(stats?.activeDevices || 0),
    brokenDevices: Number(stats?.brokenDevices || 0),
    onDevices: Number(stats?.onDevices || 0),
    occupants
  };
}

function generateRoomCode(roomName) {
  const digits = String(roomName ?? '').replace(/[^A-Za-z0-9]/g, '').toUpperCase().slice(0, 6);
  const suffix = crypto.randomBytes(2).toString('hex').toUpperCase();
  return digits ? `${digits}-${suffix}` : `P-${suffix}`;
}

export function createRoomsRouter(db, wsHub, mqttSync, { requireAuth, requireAdmin }) {
  const router = express.Router();

  // All room management endpoints are Admin-only
  router.use(requireAuth, requireAdmin);

  // GET /api/rooms
  router.get('/', (_req, res) => {
    const rooms = db.prepare('SELECT * FROM rooms ORDER BY roomName ASC').all();
    const summaries = rooms.map((r) => buildRoomSummary(db, r));

    const unassignedUsers = db.prepare(`
      SELECT uid, fullName, email, phone, role, roomId, moveInDate, userCode, createdAt
      FROM users
      WHERE role = 'user' AND (roomId = '' OR roomId IS NULL)
      ORDER BY createdAt DESC
    `).all().map((u) => mapUserRow({ ...u, roomName: '', esp32Id: '' }));

    return res.json({ rooms: summaries, unassignedUsers });
  });

  // POST /api/rooms
  router.post('/', (req, res) => {
    const roomName = String(req.body?.roomName ?? '').trim();
    if (!roomName) {
      return res.status(400).json({ error: 'Vui lòng nhập tên phòng.' });
    }

    const floor = String(req.body?.floor ?? '').trim();
    const price = Math.max(0, Number.parseInt(req.body?.price ?? '0', 10) || 0);
    const capacity = Math.max(1, Number.parseInt(req.body?.capacity ?? '2', 10) || 2);
    const rawStatus = String(req.body?.status ?? 'empty').trim().toLowerCase();
    const status = VALID_ROOM_STATUSES.has(rawStatus) ? rawStatus : 'empty';
    const esp32Id = normalizeEsp32Id(req.body?.esp32Id);

    if (!isValidEsp32Code(esp32Id)) {
      return res.status(400).json({ error: 'Mã ESP32 phải gồm đúng 6 ký tự hex cuối của MAC (vd: E2F398).' });
    }

    let roomCode = String(req.body?.roomCode ?? '').trim().toUpperCase();
    if (!roomCode) {
      roomCode = generateRoomCode(roomName);
    }

    const dupCode = db.prepare('SELECT id FROM rooms WHERE UPPER(roomCode) = ?').get(roomCode);
    if (dupCode) {
      return res.status(409).json({ error: `Mã mời phòng "${roomCode}" đã tồn tại.` });
    }

    const id = 'room-' + crypto.randomUUID().slice(0, 8);
    db.prepare(`
      INSERT INTO rooms (id, roomName, roomCode, floor, price, capacity, status, esp32Id, createdAt)
      VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
    `).run(id, roomName, roomCode, floor, price, capacity, status, esp32Id, Date.now());

    const created = db.prepare('SELECT * FROM rooms WHERE id = ?').get(id);
    wsHub?.broadcast({ type: 'rooms_changed' });
    return res.status(201).json({ room: buildRoomSummary(db, created) });
  });

  // GET /api/rooms/:id — returns room info, occupants, and ONLY ownerType='room' devices
  router.get('/:id', (req, res) => {
    const roomRow = db.prepare('SELECT * FROM rooms WHERE id = ?').get(req.params.id);
    if (!roomRow) {
      return res.status(404).json({ error: 'Không tìm thấy phòng.' });
    }

    const devices = db.prepare(`
      SELECT * FROM devices
      WHERE roomId = ? AND ownerType = 'room'
      ORDER BY createdAt DESC
    `).all(roomRow.id).map(mapDeviceRow);

    return res.json({
      room: buildRoomSummary(db, roomRow),
      devices
    });
  });

  // PUT /api/rooms/:id
  router.put('/:id', (req, res) => {
    const existing = db.prepare('SELECT * FROM rooms WHERE id = ?').get(req.params.id);
    if (!existing) {
      return res.status(404).json({ error: 'Không tìm thấy phòng.' });
    }

    const roomName = String(req.body?.roomName ?? existing.roomName).trim();
    if (!roomName) {
      return res.status(400).json({ error: 'Tên phòng không được để trống.' });
    }

    const floor = req.body?.floor !== undefined ? String(req.body.floor).trim() : existing.floor;
    const price = req.body?.price !== undefined
      ? Math.max(0, Number.parseInt(req.body.price, 10) || 0)
      : existing.price;
    const capacity = req.body?.capacity !== undefined
      ? Math.max(1, Number.parseInt(req.body.capacity, 10) || 1)
      : existing.capacity;
    const rawStatus = String(req.body?.status ?? existing.status).trim().toLowerCase();
    const status = VALID_ROOM_STATUSES.has(rawStatus) ? rawStatus : existing.status;

    const esp32Id = req.body?.esp32Id !== undefined
      ? normalizeEsp32Id(req.body.esp32Id)
      : existing.esp32Id;
    if (!isValidEsp32Code(esp32Id)) {
      return res.status(400).json({ error: 'Mã ESP32 phải gồm đúng 6 ký tự hex cuối của MAC (vd: E2F398).' });
    }

    const roomCode = req.body?.roomCode !== undefined
      ? String(req.body.roomCode).trim().toUpperCase() || existing.roomCode
      : existing.roomCode;

    const dupCode = db
      .prepare('SELECT id FROM rooms WHERE UPPER(roomCode) = ? AND id != ?')
      .get(roomCode, existing.id);
    if (dupCode) {
      return res.status(409).json({ error: `Mã mời phòng "${roomCode}" đã được dùng cho phòng khác.` });
    }

    db.prepare(`
      UPDATE rooms
      SET roomName = ?, roomCode = ?, floor = ?, price = ?, capacity = ?, status = ?, esp32Id = ?
      WHERE id = ?
    `).run(roomName, roomCode, floor, price, capacity, status, esp32Id, existing.id);

    const updated = db.prepare('SELECT * FROM rooms WHERE id = ?').get(existing.id);
    wsHub?.broadcast({ type: 'rooms_changed', roomId: existing.id });
    wsHub?.broadcast({ type: 'users_changed' });
    return res.json({ room: buildRoomSummary(db, updated) });
  });

  // DELETE /api/rooms/:id
  router.delete('/:id', (req, res) => {
    const existing = db.prepare('SELECT * FROM rooms WHERE id = ?').get(req.params.id);
    if (!existing) {
      return res.status(404).json({ error: 'Không tìm thấy phòng.' });
    }

    // Detach tenants and clear roomId on personal items; delete room-owned assets
    db.prepare("UPDATE users SET roomId = '', moveInDate = 0 WHERE roomId = ?").run(existing.id);
    db.prepare("UPDATE devices SET roomId = '' WHERE roomId = ? AND ownerType = 'personal'").run(existing.id);
    db.prepare("DELETE FROM devices WHERE roomId = ? AND ownerType = 'room'").run(existing.id);
    db.prepare('DELETE FROM rooms WHERE id = ?').run(existing.id);

    wsHub?.broadcast({ type: 'rooms_changed' });
    wsHub?.broadcast({ type: 'devices_changed' });
    wsHub?.broadcast({ type: 'users_changed' });
    return res.json({ deleted: true });
  });

  // POST /api/rooms/:id/assign-user
  router.post('/:id/assign-user', (req, res) => {
    const room = db.prepare('SELECT * FROM rooms WHERE id = ?').get(req.params.id);
    if (!room) {
      return res.status(404).json({ error: 'Không tìm thấy phòng.' });
    }

    const userId = String(req.body?.userId ?? '').trim();
    const user = db.prepare("SELECT * FROM users WHERE uid = ? AND role = 'user'").get(userId);
    if (!user) {
      return res.status(404).json({ error: 'Không tìm thấy tài khoản người thuê.' });
    }

    if (user.roomId === room.id) {
      return res.json({ room: buildRoomSummary(db, room) });
    }

    const { cnt } = db
      .prepare("SELECT COUNT(*) AS cnt FROM users WHERE roomId = ? AND role = 'user'")
      .get(room.id);
    if (cnt >= room.capacity) {
      return res.status(409).json({ error: 'Phòng đã đủ số người tối đa.' });
    }

    const previousRoomId = user.roomId;
    db.prepare('UPDATE users SET roomId = ?, moveInDate = ? WHERE uid = ?')
      .run(room.id, Date.now(), user.uid);
    db.prepare("UPDATE devices SET roomId = ? WHERE userId = ? AND ownerType = 'personal'")
      .run(room.id, user.uid);

    if (previousRoomId) syncRoomOccupancyStatus(db, previousRoomId);
    syncRoomOccupancyStatus(db, room.id);

    const updatedRoom = db.prepare('SELECT * FROM rooms WHERE id = ?').get(room.id);
    wsHub?.broadcast({ type: 'rooms_changed' });
    wsHub?.broadcast({ type: 'users_changed', targetUid: user.uid });
    wsHub?.broadcast({ type: 'devices_changed', targetUid: user.uid });

    return res.json({ room: buildRoomSummary(db, updatedRoom) });
  });

  // POST /api/rooms/:id/remove-user
  router.post('/:id/remove-user', (req, res) => {
    const room = db.prepare('SELECT * FROM rooms WHERE id = ?').get(req.params.id);
    if (!room) {
      return res.status(404).json({ error: 'Không tìm thấy phòng.' });
    }

    const userId = String(req.body?.userId ?? '').trim();
    const user = db.prepare("SELECT * FROM users WHERE uid = ? AND roomId = ? AND role = 'user'").get(userId, room.id);
    if (!user) {
      return res.status(404).json({ error: 'Người thuê này không thuộc phòng hiện tại.' });
    }

    db.prepare("UPDATE users SET roomId = '', moveInDate = 0 WHERE uid = ?").run(user.uid);
    db.prepare("UPDATE devices SET roomId = '' WHERE userId = ? AND ownerType = 'personal'").run(user.uid);
    syncRoomOccupancyStatus(db, room.id);

    const updatedRoom = db.prepare('SELECT * FROM rooms WHERE id = ?').get(room.id);
    wsHub?.broadcast({ type: 'rooms_changed' });
    wsHub?.broadcast({ type: 'users_changed', targetUid: user.uid });
    wsHub?.broadcast({ type: 'devices_changed', targetUid: user.uid });

    return res.json({ room: buildRoomSummary(db, updatedRoom) });
  });

  // POST /api/rooms/:id/turn-off-all — turn off all shared room electronics + publish MQTT OFF
  router.post('/:id/turn-off-all', (req, res) => {
    const room = db.prepare('SELECT * FROM rooms WHERE id = ?').get(req.params.id);
    if (!room) {
      return res.status(404).json({ error: 'Không tìm thấy phòng.' });
    }

    const roomElectronics = db.prepare(`
      SELECT id, gpioPin, isOn
      FROM devices
      WHERE roomId = ? AND ownerType = 'room' AND LOWER(category) IN ('electronics', 'electronic', 'điện tử')
    `).all(room.id);

    db.prepare(`
      UPDATE devices
      SET isOn = 0
      WHERE roomId = ? AND ownerType = 'room'
    `).run(room.id);

    let mqttSent = 0;
    if (room.esp32Id) {
      for (const dev of roomElectronics) {
        if (mqttSync?.publishSwitch(room.esp32Id, dev.id, false, Number(dev.gpioPin || 0))) {
          mqttSent++;
        }
      }
    }

    wsHub?.broadcast({ type: 'devices_changed', roomId: room.id });
    wsHub?.broadcast({ type: 'rooms_changed', roomId: room.id });

    return res.json({
      turnedOffCount: roomElectronics.length,
      mqttSent,
      esp32Id: room.esp32Id || ''
    });
  });

  return router;
}

export function createUsersAdminRouter(db, wsHub, { requireAuth, requireAdmin }) {
  const router = express.Router();
  router.use(requireAuth, requireAdmin);

  // GET /api/users — list tenant accounts (role='user') without exposing personal items
  router.get('/', (_req, res) => {
    const rows = db.prepare(`
      SELECT u.uid, u.fullName, u.email, u.phone, u.role, u.roomId, u.moveInDate, u.userCode, u.createdAt,
             r.roomName AS roomName, r.esp32Id AS esp32Id
      FROM users u
      LEFT JOIN rooms r ON u.roomId = r.id
      WHERE u.role = 'user'
      ORDER BY u.createdAt DESC
    `).all();
    return res.json({ users: rows.map(mapUserRow) });
  });

  // POST /api/users — Admin creates a tenant account without losing their own session
  router.post('/', (req, res) => {
    const fullName = String(req.body?.fullName ?? '').trim();
    const email = String(req.body?.email ?? '').trim().toLowerCase();
    const password = String(req.body?.password ?? '');
    const phone = String(req.body?.phone ?? '').trim();
    const roomId = String(req.body?.roomId ?? '').trim();

    if (!fullName || !email || !password) {
      return res.status(400).json({ error: 'Vui lòng nhập họ tên, email và mật khẩu.' });
    }
    if (!EMAIL_REGEX.test(email)) {
      return res.status(400).json({ error: 'Email không đúng định dạng.' });
    }
    if (password.length < 6) {
      return res.status(400).json({ error: 'Mật khẩu phải có ít nhất 6 ký tự.' });
    }

    const dup = db.prepare('SELECT uid FROM users WHERE LOWER(email) = ?').get(email);
    if (dup) {
      return res.status(409).json({ error: 'Email này đã tồn tại trong hệ thống.' });
    }

    if (roomId) {
      const room = db.prepare('SELECT * FROM rooms WHERE id = ?').get(roomId);
      if (!room) {
        return res.status(404).json({ error: 'Phòng được chọn không tồn tại.' });
      }
      const { cnt } = db
        .prepare("SELECT COUNT(*) AS cnt FROM users WHERE roomId = ? AND role = 'user'")
        .get(roomId);
      if (cnt >= room.capacity) {
        return res.status(409).json({ error: 'Phòng được chọn đã đủ sức chứa.' });
      }
    }

    const { cnt: userCount } = db.prepare("SELECT COUNT(*) AS cnt FROM users WHERE role = 'user'").get();
    const uid = 'user-' + crypto.randomUUID().slice(0, 12);
    const userCode = `ND-${String((userCount || 0) + 1).padStart(3, '0')}`;
    const now = Date.now();
    const passwordHash = bcrypt.hashSync(password, 10);

    db.prepare(`
      INSERT INTO users (uid, fullName, email, passwordHash, phone, role, roomId, moveInDate, userCode, createdAt)
      VALUES (?, ?, ?, ?, ?, 'user', ?, ?, ?, ?)
    `).run(uid, fullName, email, passwordHash, phone, roomId, roomId ? now : 0, userCode, now);

    if (roomId) syncRoomOccupancyStatus(db, roomId);

    const created = db.prepare(`
      SELECT u.*, r.roomName AS roomName, r.esp32Id AS esp32Id
      FROM users u LEFT JOIN rooms r ON u.roomId = r.id
      WHERE u.uid = ?
    `).get(uid);

    wsHub?.broadcast({ type: 'users_changed' });
    if (roomId) wsHub?.broadcast({ type: 'rooms_changed', roomId });

    return res.status(201).json({ user: mapUserRow(created) });
  });

  return router;
}
