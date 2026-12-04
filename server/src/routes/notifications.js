import crypto from 'node:crypto';
import express from 'express';

const VALID_SCOPES = new Set(['all', 'room', 'user']);
const VALID_CATEGORIES = new Set(['rent', 'maintenance', 'general']);

function isNotificationVisibleToUser(notif, user) {
  if (notif.targetScope === 'all') return true;
  if (notif.targetScope === 'room') {
    return Boolean(user.roomId) && notif.targetRoomId === user.roomId;
  }
  if (notif.targetScope === 'user') {
    return notif.targetUserId === user.uid;
  }
  return false;
}

function buildTargetLabel(db, notif) {
  if (notif.targetScope === 'all') return 'Toàn khu trọ';
  if (notif.targetScope === 'room') {
    const room = db.prepare('SELECT roomName FROM rooms WHERE id = ?').get(notif.targetRoomId);
    return room?.roomName || notif.targetRoomId || 'Phòng';
  }
  const user = db.prepare('SELECT fullName, roomId FROM users WHERE uid = ?').get(notif.targetUserId);
  if (!user) return notif.targetUserId || 'Khách thuê';
  if (user.roomId) {
    const room = db.prepare('SELECT roomName FROM rooms WHERE id = ?').get(user.roomId);
    if (room?.roomName) return `${user.fullName} (${room.roomName})`;
  }
  return user.fullName;
}

function countRecipients(db, notif) {
  if (notif.targetScope === 'all') {
    return db.prepare("SELECT COUNT(*) AS cnt FROM users WHERE role = 'user'").get()?.cnt || 0;
  }
  if (notif.targetScope === 'room') {
    return db.prepare("SELECT COUNT(*) AS cnt FROM users WHERE role = 'user' AND roomId = ?").get(notif.targetRoomId)?.cnt || 0;
  }
  return db.prepare("SELECT COUNT(*) AS cnt FROM users WHERE role = 'user' AND uid = ?").get(notif.targetUserId)?.cnt || 0;
}

function mapAdminNotification(db, row) {
  const readCount = db
    .prepare('SELECT COUNT(*) AS cnt FROM notification_reads WHERE notificationId = ?')
    .get(row.id)?.cnt || 0;
  return {
    id: row.id,
    senderUid: row.senderUid,
    senderName: row.senderName || 'Chủ nhà',
    targetScope: row.targetScope,
    targetRoomId: row.targetRoomId || '',
    targetUserId: row.targetUserId || '',
    targetLabel: buildTargetLabel(db, row),
    title: row.title,
    message: row.message,
    imageBase64: row.imageBase64 || '',
    category: row.category || 'general',
    createdAt: Number(row.createdAt || 0),
    readCount: Number(readCount),
    recipientCount: Number(countRecipients(db, row)),
    isRead: true
  };
}

function mapUserNotification(row) {
  return {
    id: row.id,
    senderUid: row.senderUid,
    senderName: row.senderName || 'Chủ nhà',
    targetScope: row.targetScope,
    targetRoomId: row.targetRoomId || '',
    targetUserId: row.targetUserId || '',
    targetLabel: row.roomName ? row.roomName : (row.targetScope === 'all' ? 'Toàn khu trọ' : 'Riêng bạn'),
    title: row.title,
    message: row.message,
    imageBase64: row.imageBase64 || '',
    category: row.category || 'general',
    createdAt: Number(row.createdAt || 0),
    isRead: Boolean(row.readAt),
    readAt: Number(row.readAt || 0)
  };
}

export function createNotificationsRouter(db, wsHub, { requireAuth, requireAdmin }) {
  const router = express.Router();
  router.use(requireAuth);

  // GET /api/notifications — Admin sees sent notifications; Tenant sees notifications addressed to them
  router.get('/', (req, res) => {
    if (req.user.role === 'admin') {
      const rows = db
        .prepare('SELECT * FROM notifications ORDER BY createdAt DESC LIMIT 50')
        .all();
      const notifications = rows.map((r) => mapAdminNotification(db, r));
      return res.json({ notifications, unreadCount: 0 });
    }

    const roomId = req.user.roomId || '';
    const rows = db.prepare(`
      SELECT n.*, nr.readAt AS readAt, r.roomName AS roomName
      FROM notifications n
      LEFT JOIN notification_reads nr
        ON nr.notificationId = n.id AND nr.userUid = ?
      LEFT JOIN rooms r
        ON r.id = n.targetRoomId
      WHERE n.targetScope = 'all'
         OR (n.targetScope = 'room' AND ? != '' AND n.targetRoomId = ?)
         OR (n.targetScope = 'user' AND n.targetUserId = ?)
      ORDER BY n.createdAt DESC
      LIMIT 50
    `).all(req.user.uid, roomId, roomId, req.user.uid);

    const notifications = rows.map(mapUserNotification);
    const unreadCount = notifications.filter((n) => !n.isRead).length;
    return res.json({ notifications, unreadCount });
  });

  // POST /api/notifications — Admin sends a notification to all / room / user
  router.post('/', requireAdmin, (req, res) => {
    const body = req.body || {};
    const title = String(body.title ?? '').trim().slice(0, 140);
    const message = String(body.message ?? '').trim().slice(0, 2000);
    if (!title || !message) {
      return res.status(400).json({ error: 'Vui lòng nhập đầy đủ tiêu đề và nội dung thông báo.' });
    }

    const rawScope = String(body.targetScope ?? 'all').trim().toLowerCase();
    const targetScope = VALID_SCOPES.has(rawScope) ? rawScope : 'all';

    const rawCategory = String(body.category ?? 'general').trim().toLowerCase();
    const category = VALID_CATEGORIES.has(rawCategory) ? rawCategory : 'general';
    const imageBase64 = String(body.imageBase64 ?? '').trim();
    if (imageBase64.length > 3_500_000) {
      return res.status(400).json({ error: 'Ảnh đính kèm quá lớn (tối đa ~2.5MB).' });
    }

    let targetRoomId = String(body.targetRoomId ?? '').trim();
    let targetUserId = String(body.targetUserId ?? '').trim();

    if (targetScope === 'room') {
      if (!targetRoomId) {
        return res.status(400).json({ error: 'Vui lòng chọn phòng nhận thông báo.' });
      }
      const room = db.prepare('SELECT id FROM rooms WHERE id = ?').get(targetRoomId);
      if (!room) {
        return res.status(404).json({ error: 'Phòng được chọn không tồn tại.' });
      }
      targetUserId = '';
    } else if (targetScope === 'user') {
      if (!targetUserId) {
        return res.status(400).json({ error: 'Vui lòng chọn khách thuê nhận thông báo.' });
      }
      const tenant = db.prepare("SELECT uid FROM users WHERE uid = ? AND role = 'user'").get(targetUserId);
      if (!tenant) {
        return res.status(404).json({ error: 'Khách thuê được chọn không tồn tại.' });
      }
      targetRoomId = '';
    } else {
      targetRoomId = '';
      targetUserId = '';
    }

    const id = 'notif-' + crypto.randomUUID().slice(0, 12);
    const createdAt = Date.now();
    db.prepare(`
      INSERT INTO notifications (
        id, senderUid, senderName, targetScope, targetRoomId, targetUserId,
        title, message, imageBase64, category, createdAt
      ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
    `).run(
      id,
      req.user.uid,
      req.user.fullName || 'Chủ nhà',
      targetScope,
      targetRoomId,
      targetUserId,
      title,
      message,
      imageBase64,
      category,
      createdAt
    );

    const created = db.prepare('SELECT * FROM notifications WHERE id = ?').get(id);
    wsHub?.broadcast({
      type: 'notifications_changed',
      targetScope,
      targetRoomId,
      targetUserId
    });

    return res.status(201).json({ notification: mapAdminNotification(db, created) });
  });

  // POST /api/notifications/read-all — Tenant marks all visible notifications as read
  router.post('/read-all', (req, res) => {
    if (req.user.role === 'admin') {
      return res.json({ ok: true, markedCount: 0 });
    }
    const roomId = req.user.roomId || '';
    const rows = db.prepare(`
      SELECT n.id
      FROM notifications n
      LEFT JOIN notification_reads nr
        ON nr.notificationId = n.id AND nr.userUid = ?
      WHERE nr.readAt IS NULL
        AND (
          n.targetScope = 'all'
          OR (n.targetScope = 'room' AND ? != '' AND n.targetRoomId = ?)
          OR (n.targetScope = 'user' AND n.targetUserId = ?)
        )
    `).all(req.user.uid, roomId, roomId, req.user.uid);

    const now = Date.now();
    const insertRead = db.prepare(
      'INSERT OR IGNORE INTO notification_reads (notificationId, userUid, readAt) VALUES (?, ?, ?)'
    );
    for (const row of rows) {
      insertRead.run(row.id, req.user.uid, now);
    }
    return res.json({ ok: true, markedCount: rows.length });
  });

  // PATCH /api/notifications/:id/read — Tenant marks one notification as read
  router.patch('/:id/read', (req, res) => {
    const notif = db.prepare('SELECT * FROM notifications WHERE id = ?').get(req.params.id);
    if (!notif) {
      return res.status(404).json({ error: 'Không tìm thấy thông báo.' });
    }
    if (req.user.role !== 'admin' && !isNotificationVisibleToUser(notif, req.user)) {
      return res.status(403).json({ error: 'Bạn không có quyền truy cập thông báo này.' });
    }
    if (req.user.role === 'user') {
      db.prepare(
        'INSERT OR IGNORE INTO notification_reads (notificationId, userUid, readAt) VALUES (?, ?, ?)'
      ).run(notif.id, req.user.uid, Date.now());
    }
    return res.json({ ok: true, id: notif.id });
  });

  // DELETE /api/notifications/:id — Admin recalls/deletes a sent notification
  router.delete('/:id', requireAdmin, (req, res) => {
    const existing = db.prepare('SELECT * FROM notifications WHERE id = ?').get(req.params.id);
    if (!existing) {
      return res.status(404).json({ error: 'Không tìm thấy thông báo.' });
    }
    db.prepare('DELETE FROM notifications WHERE id = ?').run(existing.id);
    wsHub?.broadcast({ type: 'notifications_changed' });
    return res.json({ deleted: true });
  });

  return router;
}
