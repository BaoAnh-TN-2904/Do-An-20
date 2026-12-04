import fs from 'node:fs';
import path from 'node:path';
import crypto from 'node:crypto';
import { DatabaseSync } from 'node:sqlite';
import bcrypt from 'bcryptjs';

/**
 * Normalizes an ESP32 MAC/ID into its uppercase 6-character suffix.
 */
export function normalizeEsp32Id(esp32Id) {
  const clean = String(esp32Id ?? '')
    .trim()
    .toUpperCase()
    .replace(/[:\-\s]/g, '');
  return clean.length > 6 ? clean.slice(-6) : clean;
}

export function isValidEsp32Code(code) {
  return code === '' || /^[0-9A-F]{6}$/.test(code);
}

export function mapRoomRow(row) {
  if (!row) return null;
  return {
    id: row.id,
    roomName: row.roomName,
    roomCode: row.roomCode,
    floor: row.floor,
    price: Number(row.price || 0),
    capacity: Number(row.capacity || 2),
    status: row.status || 'empty',
    esp32Id: row.esp32Id || '',
    createdAt: Number(row.createdAt || 0)
  };
}

export function mapUserRow(row) {
  if (!row) return null;
  return {
    uid: row.uid,
    fullName: row.fullName,
    email: row.email,
    phone: row.phone || '',
    role: row.role === 'admin' ? 'admin' : 'user',
    roomId: row.roomId || '',
    roomName: row.roomName || '',
    esp32Id: row.esp32Id || '',
    moveInDate: Number(row.moveInDate || 0),
    userCode: row.userCode || '',
    createdAt: Number(row.createdAt || 0)
  };
}

export function mapDeviceRow(row) {
  if (!row) return null;
  return {
    id: row.id,
    devicedId: row.devicedId || row.id,
    roomId: row.roomId || '',
    userId: row.userId || '',
    ownerType: row.ownerType === 'room' ? 'room' : 'personal',
    name: row.name,
    category: row.category || 'other',
    gpioPin: Number(row.gpioPin || 0),
    imageBase64: row.imageBase64 || '',
    note: row.note || '',
    purchaseDate: row.purchaseDate || '',
    purchasePrice: String(row.purchasePrice ?? '0'),
    status: row.status === 'broken' ? 'broken' : 'active',
    isOn: Boolean(row.isOn),
    provisionStatus: row.provisionStatus || 'NONE',
    provisionMessage: row.provisionMessage || '',
    createdAt: row.createdAt || ''
  };
}

export function createDatabase(dbPath, seedConfig) {
  if (dbPath !== ':memory:') {
    fs.mkdirSync(path.dirname(dbPath), { recursive: true });
  }

  const db = new DatabaseSync(dbPath);
  db.exec('PRAGMA journal_mode = WAL;');
  db.exec('PRAGMA foreign_keys = ON;');

  db.exec(`
    CREATE TABLE IF NOT EXISTS rooms (
      id TEXT PRIMARY KEY,
      roomName TEXT NOT NULL,
      roomCode TEXT NOT NULL UNIQUE,
      floor TEXT NOT NULL DEFAULT '',
      price INTEGER NOT NULL DEFAULT 0,
      capacity INTEGER NOT NULL DEFAULT 2,
      status TEXT NOT NULL DEFAULT 'empty' CHECK (status IN ('empty', 'occupied', 'maintenance')),
      esp32Id TEXT NOT NULL DEFAULT '',
      createdAt INTEGER NOT NULL
    );

    CREATE TABLE IF NOT EXISTS users (
      uid TEXT PRIMARY KEY,
      fullName TEXT NOT NULL,
      email TEXT NOT NULL UNIQUE,
      passwordHash TEXT NOT NULL,
      phone TEXT NOT NULL DEFAULT '',
      role TEXT NOT NULL DEFAULT 'user' CHECK (role IN ('admin', 'user')),
      roomId TEXT NOT NULL DEFAULT '',
      moveInDate INTEGER NOT NULL DEFAULT 0,
      userCode TEXT NOT NULL DEFAULT '',
      createdAt INTEGER NOT NULL
    );

    CREATE TABLE IF NOT EXISTS devices (
      id TEXT PRIMARY KEY,
      devicedId TEXT NOT NULL,
      roomId TEXT NOT NULL DEFAULT '',
      userId TEXT NOT NULL,
      ownerType TEXT NOT NULL DEFAULT 'personal' CHECK (ownerType IN ('room', 'personal')),
      name TEXT NOT NULL,
      category TEXT NOT NULL DEFAULT 'other',
      gpioPin INTEGER NOT NULL DEFAULT 0,
      imageBase64 TEXT NOT NULL DEFAULT '',
      note TEXT NOT NULL DEFAULT '',
      purchaseDate TEXT NOT NULL DEFAULT '',
      purchasePrice TEXT NOT NULL DEFAULT '0',
      status TEXT NOT NULL DEFAULT 'active' CHECK (status IN ('active', 'broken')),
      isOn INTEGER NOT NULL DEFAULT 0,
      provisionStatus TEXT NOT NULL DEFAULT 'NONE',
      provisionMessage TEXT NOT NULL DEFAULT '',
      createdAt TEXT NOT NULL
    );

    CREATE INDEX IF NOT EXISTS idx_users_roomId ON users(roomId);
    CREATE INDEX IF NOT EXISTS idx_devices_roomId ON devices(roomId);
    CREATE INDEX IF NOT EXISTS idx_devices_userId ON devices(userId);
    CREATE INDEX IF NOT EXISTS idx_devices_ownerType ON devices(ownerType);

    CREATE TABLE IF NOT EXISTS notifications (
      id TEXT PRIMARY KEY,
      senderUid TEXT NOT NULL,
      senderName TEXT NOT NULL DEFAULT '',
      targetScope TEXT NOT NULL CHECK (targetScope IN ('all', 'room', 'user')),
      targetRoomId TEXT NOT NULL DEFAULT '',
      targetUserId TEXT NOT NULL DEFAULT '',
      title TEXT NOT NULL,
      message TEXT NOT NULL,
      category TEXT NOT NULL DEFAULT 'general' CHECK (category IN ('rent', 'maintenance', 'general')),
      createdAt INTEGER NOT NULL
    );

    CREATE TABLE IF NOT EXISTS notification_reads (
      notificationId TEXT NOT NULL,
      userUid TEXT NOT NULL,
      readAt INTEGER NOT NULL,
      PRIMARY KEY (notificationId, userUid),
      FOREIGN KEY (notificationId) REFERENCES notifications(id) ON DELETE CASCADE
    );

    CREATE INDEX IF NOT EXISTS idx_notifications_createdAt ON notifications(createdAt);
    CREATE INDEX IF NOT EXISTS idx_notifications_targetRoom ON notifications(targetRoomId);
    CREATE INDEX IF NOT EXISTS idx_notifications_targetUser ON notifications(targetUserId);

    CREATE TABLE IF NOT EXISTS chat_conversations (
      id TEXT PRIMARY KEY,
      type TEXT NOT NULL CHECK (type IN ('direct', 'room')),
      roomId TEXT NOT NULL DEFAULT '',
      userA TEXT NOT NULL DEFAULT '',
      userB TEXT NOT NULL DEFAULT '',
      lastMessageText TEXT NOT NULL DEFAULT '',
      lastMessageAt INTEGER NOT NULL DEFAULT 0,
      createdAt INTEGER NOT NULL
    );

    CREATE TABLE IF NOT EXISTS chat_messages (
      id TEXT PRIMARY KEY,
      conversationId TEXT NOT NULL,
      senderUid TEXT NOT NULL,
      senderName TEXT NOT NULL DEFAULT '',
      senderRole TEXT NOT NULL DEFAULT 'user',
      text TEXT NOT NULL DEFAULT '',
      imageBase64 TEXT NOT NULL DEFAULT '',
      isDeleted INTEGER NOT NULL DEFAULT 0,
      deletedByUid TEXT NOT NULL DEFAULT '',
      createdAt INTEGER NOT NULL,
      FOREIGN KEY (conversationId) REFERENCES chat_conversations(id) ON DELETE CASCADE
    );

    CREATE TABLE IF NOT EXISTS chat_reads (
      conversationId TEXT NOT NULL,
      userUid TEXT NOT NULL,
      lastReadAt INTEGER NOT NULL DEFAULT 0,
      PRIMARY KEY (conversationId, userUid),
      FOREIGN KEY (conversationId) REFERENCES chat_conversations(id) ON DELETE CASCADE
    );

    CREATE INDEX IF NOT EXISTS idx_chat_conv_userA ON chat_conversations(userA);
    CREATE INDEX IF NOT EXISTS idx_chat_conv_userB ON chat_conversations(userB);
    CREATE INDEX IF NOT EXISTS idx_chat_conv_roomId ON chat_conversations(roomId);
    CREATE INDEX IF NOT EXISTS idx_chat_messages_conv_created ON chat_messages(conversationId, createdAt);
  `);

  ensureNotificationsImageColumn(db);
  seedInitialData(db, seedConfig);
  return db;
}

function ensureNotificationsImageColumn(db) {
  const cols = db.prepare('PRAGMA table_info(notifications)').all();
  if (!cols.some((c) => c.name === 'imageBase64')) {
    db.exec("ALTER TABLE notifications ADD COLUMN imageBase64 TEXT NOT NULL DEFAULT ''");
  }
}

function seedInitialData(db, seedConfig) {
  const countRow = db.prepare('SELECT COUNT(*) AS cnt FROM users').get();
  if (countRow && countRow.cnt > 0) return;

  const now = Date.now();
  const adminUid = 'admin-' + crypto.randomUUID().slice(0, 8);
  const userUid = 'user-' + crypto.randomUUID().slice(0, 8);
  const room101Id = 'room-101';
  const room102Id = 'room-102';

  const insertRoom = db.prepare(`
    INSERT INTO rooms (id, roomName, roomCode, floor, price, capacity, status, esp32Id, createdAt)
    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
  `);
  insertRoom.run(room101Id, 'Phòng 101', 'P101', 'Tầng 1', 2800000, 2, 'occupied', '', now);
  insertRoom.run(room102Id, 'Phòng 102', 'P102', 'Tầng 1', 3200000, 3, 'empty', '', now);

  const insertUser = db.prepare(`
    INSERT INTO users (uid, fullName, email, passwordHash, phone, role, roomId, moveInDate, userCode, createdAt)
    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
  `);

  const adminHash = bcrypt.hashSync(seedConfig.adminPassword, 10);
  const userHash = bcrypt.hashSync(seedConfig.userPassword, 10);

  insertUser.run(
    adminUid,
    seedConfig.adminName,
    seedConfig.adminEmail,
    adminHash,
    '',
    'admin',
    '',
    0,
    'AD-001',
    now
  );

  insertUser.run(
    userUid,
    seedConfig.userName,
    seedConfig.userEmail,
    userHash,
    seedConfig.userPhone,
    'user',
    room101Id,
    now,
    'ND-001',
    now
  );

  const insertDevice = db.prepare(`
    INSERT INTO devices (
      id, devicedId, roomId, userId, ownerType, name, category, gpioPin,
      imageBase64, note, purchaseDate, purchasePrice, status, isOn,
      provisionStatus, provisionMessage, createdAt
    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
  `);

  // Shared room devices in Phòng 101 (managed by admin, toggled/reported by tenant)
  const dev1 = crypto.randomUUID();
  const dev2 = crypto.randomUUID();
  insertDevice.run(
    dev1, dev1, room101Id, adminUid, 'room',
    'Đèn trần phòng 101', 'electronics', 14,
    '', 'Tài sản bàn giao khi nhận phòng', String(now), '350000', 'active', 0,
    'NONE', '', String(now)
  );
  insertDevice.run(
    dev2, dev2, room101Id, adminUid, 'room',
    'Giường gỗ 1m6', 'furniture', 0,
    '', 'Giường kèm nệm do chủ nhà cung cấp', String(now), '2500000', 'active', 0,
    'NONE', '', String(now + 1)
  );

  // Personal item of the sample tenant (hidden from admin)
  const dev3 = crypto.randomUUID();
  insertDevice.run(
    dev3, dev3, room101Id, userUid, 'personal',
    'Laptop làm việc', 'personal_items', 0,
    '', 'Đồ cá nhân của người thuê', String(now), '15000000', 'active', 0,
    'NONE', '', String(now + 2)
  );
}

/**
 * Recalculates room status ('empty' vs 'occupied') unless the room is under 'maintenance'.
 */
export function syncRoomOccupancyStatus(db, roomId) {
  if (!roomId) return;
  const room = db.prepare('SELECT id, status FROM rooms WHERE id = ?').get(roomId);
  if (!room || room.status === 'maintenance') return;

  const { cnt } = db
    .prepare("SELECT COUNT(*) AS cnt FROM users WHERE roomId = ? AND role = 'user'")
    .get(roomId);

  const nextStatus = cnt > 0 ? 'occupied' : 'empty';
  if (nextStatus !== room.status) {
    db.prepare('UPDATE rooms SET status = ? WHERE id = ?').run(nextStatus, roomId);
  }
}

export function getUserWithRoom(db, uid) {
  const row = db.prepare(`
    SELECT u.*, r.roomName AS roomName, r.esp32Id AS esp32Id
    FROM users u
    LEFT JOIN rooms r ON u.roomId = r.id
    WHERE u.uid = ?
  `).get(uid);
  return mapUserRow(row);
}

/**
 * Returns only devices the user is authorized to access under 2-role RBAC:
 * - admin: room-owned assets only (optionally filtered by roomId), never personal items
 * - user: shared room assets in their assigned room + their own personal items
 */
export function getAuthorizedDevicesForUser(db, user, roomIdFilter = '') {
  if (user.role === 'admin') {
    const rows = roomIdFilter
      ? db.prepare("SELECT * FROM devices WHERE ownerType = 'room' AND roomId = ? ORDER BY createdAt DESC").all(roomIdFilter)
      : db.prepare("SELECT * FROM devices WHERE ownerType = 'room' ORDER BY createdAt DESC").all();
    return rows.map(mapDeviceRow);
  }

  const rows = user.roomId
    ? db.prepare(`
        SELECT * FROM devices
        WHERE (roomId = ? AND ownerType = 'room')
           OR (userId = ? AND ownerType = 'personal')
        ORDER BY createdAt DESC
      `).all(user.roomId, user.uid)
    : db.prepare(`
        SELECT * FROM devices
        WHERE userId = ? AND ownerType = 'personal'
        ORDER BY createdAt DESC
      `).all(user.uid);

  return rows.map(mapDeviceRow);
}
