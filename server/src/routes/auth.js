import crypto from 'node:crypto';
import express from 'express';
import bcrypt from 'bcryptjs';
import { getUserWithRoom, mapRoomRow, syncRoomOccupancyStatus } from '../db/database.js';
import { signToken } from '../middleware/auth.js';

const EMAIL_REGEX = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;

export function createAuthRouter(db, jwtSecret, wsHub, { requireAuth }, mqttSync = null) {
  const router = express.Router();

  const attachSmartStatus = (room) => {
    if (!room) return null;
    return {
      ...room,
      smartStatus: mqttSync?.getSmartStatus?.(room.esp32Id) || null
    };
  };

  // POST /api/auth/login
  router.post('/login', (req, res) => {
    const email = String(req.body?.email ?? '').trim().toLowerCase();
    const password = String(req.body?.password ?? '');

    if (!email || !password) {
      return res.status(400).json({ error: 'Vui lòng điền đầy đủ Email và Mật khẩu.' });
    }
    if (!EMAIL_REGEX.test(email)) {
      return res.status(400).json({ error: 'Email không đúng định dạng.' });
    }
    if (password.length < 6) {
      return res.status(400).json({ error: 'Mật khẩu phải có ít nhất 6 ký tự.' });
    }

    const row = db.prepare('SELECT * FROM users WHERE LOWER(email) = ?').get(email);
    if (!row || !bcrypt.compareSync(password, row.passwordHash)) {
      return res.status(401).json({ error: 'Email hoặc mật khẩu không chính xác!' });
    }

    const user = getUserWithRoom(db, row.uid);
    const room = user.roomId
      ? attachSmartStatus(mapRoomRow(db.prepare('SELECT * FROM rooms WHERE id = ?').get(user.roomId)))
      : null;
    const token = signToken(user, jwtSecret);

    return res.json({ token, user, room });
  });

  // POST /api/auth/register — ALWAYS creates role='user', roomId=''
  router.post('/register', (req, res) => {
    const fullName = String(req.body?.fullName ?? '').trim();
    const email = String(req.body?.email ?? '').trim().toLowerCase();
    const password = String(req.body?.password ?? '');
    const phone = String(req.body?.phone ?? '').trim();

    if (!fullName || !email || !password) {
      return res.status(400).json({ error: 'Vui lòng điền đầy đủ thông tin.' });
    }
    if (!EMAIL_REGEX.test(email)) {
      return res.status(400).json({ error: 'Email không đúng định dạng.' });
    }
    if (password.length < 6) {
      return res.status(400).json({ error: 'Mật khẩu phải có ít nhất 6 ký tự.' });
    }

    const existing = db.prepare('SELECT uid FROM users WHERE LOWER(email) = ?').get(email);
    if (existing) {
      return res.status(409).json({ error: 'Email này đã được đăng ký!' });
    }

    const { cnt } = db.prepare("SELECT COUNT(*) AS cnt FROM users WHERE role = 'user'").get();
    const uid = 'user-' + crypto.randomUUID().slice(0, 12);
    const userCode = `ND-${String((cnt || 0) + 1).padStart(3, '0')}`;
    const passwordHash = bcrypt.hashSync(password, 10);
    const now = Date.now();

    db.prepare(`
      INSERT INTO users (uid, fullName, email, passwordHash, phone, role, roomId, moveInDate, userCode, createdAt)
      VALUES (?, ?, ?, ?, ?, 'user', '', 0, ?, ?)
    `).run(uid, fullName, email, passwordHash, phone, userCode, now);

    const user = getUserWithRoom(db, uid);
    wsHub?.broadcast({ type: 'users_changed', scope: 'admin_only' });

    return res.status(201).json({
      message: 'Đăng ký thành công!',
      user
    });
  });

  // GET /api/auth/me
  router.get('/me', requireAuth, (req, res) => {
    const room = req.user.roomId
      ? attachSmartStatus(mapRoomRow(db.prepare('SELECT * FROM rooms WHERE id = ?').get(req.user.roomId)))
      : null;
    return res.json({ user: req.user, room });
  });

  // PATCH /api/auth/me — users may ONLY update fullName and phone (cannot touch role, roomId, esp32Id)
  router.patch('/me', requireAuth, (req, res) => {
    const body = req.body || {};
    if (body.role !== undefined || body.roomId !== undefined || body.esp32Id !== undefined || body.roomName !== undefined) {
      return res.status(403).json({
        error: 'Bạn không có quyền tự thay đổi vai trò, phòng hoặc mã ESP32.'
      });
    }

    const fullName = String(body.fullName ?? '').trim();
    const phone = body.phone !== undefined ? String(body.phone).trim() : req.user.phone;

    if (!fullName) {
      return res.status(400).json({ error: 'Vui lòng nhập họ và tên!' });
    }

    db.prepare('UPDATE users SET fullName = ?, phone = ? WHERE uid = ?')
      .run(fullName, phone, req.user.uid);

    const updated = getUserWithRoom(db, req.user.uid);
    wsHub?.broadcast({ type: 'users_changed', targetUid: req.user.uid });
    return res.json({ user: updated });
  });

  // POST /api/auth/join-room — tenant enters roomCode provided by Admin
  router.post('/join-room', requireAuth, (req, res) => {
    if (req.user.role === 'admin') {
      return res.status(403).json({ error: 'Tài khoản Chủ nhà không tham gia phòng bằng mã mời.' });
    }

    const roomCode = String(req.body?.roomCode ?? '').trim().toUpperCase();
    if (!roomCode) {
      return res.status(400).json({ error: 'Vui lòng nhập mã phòng do chủ nhà cung cấp.' });
    }

    const room = db.prepare('SELECT * FROM rooms WHERE UPPER(roomCode) = ?').get(roomCode);
    if (!room) {
      return res.status(404).json({ error: 'Mã phòng không tồn tại. Vui lòng kiểm tra lại.' });
    }
    if (room.status === 'maintenance') {
      return res.status(409).json({ error: 'Phòng này đang bảo trì, chưa thể nhận người thuê.' });
    }
    if (req.user.roomId === room.id) {
      return res.json({ user: req.user, room: mapRoomRow(room) });
    }

    const { cnt } = db
      .prepare("SELECT COUNT(*) AS cnt FROM users WHERE roomId = ? AND role = 'user'")
      .get(room.id);
    if (cnt >= room.capacity) {
      return res.status(409).json({ error: 'Phòng đã đạt sức chứa tối đa.' });
    }

    const previousRoomId = req.user.roomId;
    db.prepare('UPDATE users SET roomId = ?, moveInDate = ? WHERE uid = ?')
      .run(room.id, Date.now(), req.user.uid);

    if (previousRoomId) {
      db.prepare("UPDATE devices SET roomId = ? WHERE userId = ? AND ownerType = 'personal'")
        .run(room.id, req.user.uid);
      syncRoomOccupancyStatus(db, previousRoomId);
    } else {
      db.prepare("UPDATE devices SET roomId = ? WHERE userId = ? AND ownerType = 'personal'")
        .run(room.id, req.user.uid);
    }

    syncRoomOccupancyStatus(db, room.id);

    const updatedUser = getUserWithRoom(db, req.user.uid);
    const updatedRoom = attachSmartStatus(mapRoomRow(db.prepare('SELECT * FROM rooms WHERE id = ?').get(room.id)));
    wsHub?.broadcast({ type: 'rooms_changed' });
    wsHub?.broadcast({ type: 'devices_changed', targetUid: req.user.uid });

    return res.json({ user: updatedUser, room: updatedRoom });
  });

  return router;
}
