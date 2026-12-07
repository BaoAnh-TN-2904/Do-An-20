import crypto from 'node:crypto';
import express from 'express';
import { DAY_MS } from '../db/database.js';

export function getCurrentMonthKey(now = Date.now()) {
  const d = new Date(now);
  const year = d.getFullYear();
  const month = String(d.getMonth() + 1).padStart(2, '0');
  return `${year}-${month}`;
}

export function isValidMonthKey(monthKey) {
  return /^\d{4}-(0[1-9]|1[0-2])$/.test(String(monthKey ?? '').trim());
}

export function computeDefaultDueDate(monthKey, dueDay = 5) {
  const [yearStr, monthStr] = String(monthKey).split('-');
  const year = Number(yearStr);
  const monthIndex = Number(monthStr) - 1;
  const maxDay = new Date(year, monthIndex + 1, 0).getDate();
  const safeDay = Math.max(1, Math.min(maxDay, Number(dueDay) || 5));
  return new Date(year, monthIndex, safeDay, 9, 0, 0, 0).getTime();
}

export function ensureMonthlyRentChecklists(db, monthKey, { includeEmpty = false, dueDay = 5, now = Date.now() } = {}) {
  if (!isValidMonthKey(monthKey)) return 0;

  const rooms = includeEmpty
    ? db.prepare('SELECT id, price FROM rooms').all()
    : db.prepare(`
        SELECT r.id, r.price
        FROM rooms r
        WHERE r.status = 'occupied'
           OR EXISTS (SELECT 1 FROM users u WHERE u.roomId = r.id AND u.role = 'user')
      `).all();

  if (rooms.length === 0) return 0;

  const defaultDue = computeDefaultDueDate(monthKey, dueDay);
  const insertStmt = db.prepare(`
    INSERT OR IGNORE INTO rent_checklists (
      id, roomId, monthKey, amount, dueDate, isPaid, paidAt, note,
      remindedBeforeAt, remindedDueAt, remindedOverdueAt, createdAt, updatedAt
    ) VALUES (?, ?, ?, ?, ?, 0, 0, '', 0, 0, 0, ?, ?)
  `);

  let createdCount = 0;
  for (const room of rooms) {
    const id = 'rent-' + crypto.randomUUID().slice(0, 12);
    const res = insertStmt.run(id, room.id, monthKey, Number(room.price || 0), defaultDue, now, now);
    if (res.changes > 0) createdCount++;
  }
  return createdCount;
}

function mapRentRow(db, row, now = Date.now()) {
  const occupants = db
    .prepare("SELECT fullName FROM users WHERE roomId = ? AND role = 'user' ORDER BY fullName ASC")
    .all(row.roomId)
    .map((u) => u.fullName);

  const isPaid = Boolean(row.isPaid);
  const dueDate = Number(row.dueDate || 0);
  const isOverdue = !isPaid && dueDate > 0 && now > dueDate;
  const isDueSoon = !isPaid && !isOverdue && dueDate > 0 && (dueDate - now <= 3 * DAY_MS);

  return {
    id: row.id,
    roomId: row.roomId,
    roomName: row.roomName || '',
    roomCode: row.roomCode || '',
    floor: row.floor || '',
    occupantNames: occupants.join(', '),
    monthKey: row.monthKey,
    amount: Number(row.amount || 0),
    dueDate,
    isPaid,
    paidAt: Number(row.paidAt || 0),
    note: row.note || '',
    isOverdue,
    isDueSoon,
    remindedBeforeAt: Number(row.remindedBeforeAt || 0),
    remindedDueAt: Number(row.remindedDueAt || 0),
    remindedOverdueAt: Number(row.remindedOverdueAt || 0),
    createdAt: Number(row.createdAt || 0),
    updatedAt: Number(row.updatedAt || 0)
  };
}

export function createRentRouter(db, wsHub, { requireAuth, requireAdmin }) {
  const router = express.Router();
  router.use(requireAuth);

  // GET /api/rent — Admin: monthly checklist across rooms; User: read-only rent history for own room
  router.get('/', (req, res) => {
    const now = Date.now();
    const currentMonthKey = getCurrentMonthKey(now);
    const requestedMonth = String(req.query.month ?? '').trim();
    const monthKey = isValidMonthKey(requestedMonth) ? requestedMonth : currentMonthKey;

    if (req.user.role === 'admin') {
      if (monthKey === currentMonthKey) {
        ensureMonthlyRentChecklists(db, monthKey, { now });
      }
      const roomIdFilter = String(req.query.roomId ?? '').trim();
      const rows = roomIdFilter
        ? db.prepare(`
            SELECT rc.*, r.roomName, r.roomCode, r.floor
            FROM rent_checklists rc
            JOIN rooms r ON r.id = rc.roomId
            WHERE rc.monthKey = ? AND rc.roomId = ?
            ORDER BY r.roomName ASC
          `).all(monthKey, roomIdFilter)
        : db.prepare(`
            SELECT rc.*, r.roomName, r.roomCode, r.floor
            FROM rent_checklists rc
            JOIN rooms r ON r.id = rc.roomId
            WHERE rc.monthKey = ?
            ORDER BY r.roomName ASC
          `).all(monthKey);

      const items = rows.map((row) => mapRentRow(db, row, now));
      const summary = {
        totalRooms: items.length,
        paidCount: items.filter((i) => i.isPaid).length,
        unpaidCount: items.filter((i) => !i.isPaid).length,
        overdueCount: items.filter((i) => i.isOverdue).length,
        totalAmount: items.reduce((sum, i) => sum + i.amount, 0),
        paidAmount: items.filter((i) => i.isPaid).reduce((sum, i) => sum + i.amount, 0)
      };

      return res.json({ monthKey, currentMonthKey, items, summary });
    }

    // Tenant: read-only access to their own room's rent checklists
    if (!req.user.roomId) {
      return res.json({
        monthKey,
        currentMonthKey,
        items: [],
        summary: { totalRooms: 0, paidCount: 0, unpaidCount: 0, overdueCount: 0, totalAmount: 0, paidAmount: 0 }
      });
    }

    ensureMonthlyRentChecklists(db, currentMonthKey, { now });

    const rows = requestedMonth && isValidMonthKey(requestedMonth)
      ? db.prepare(`
          SELECT rc.*, r.roomName, r.roomCode, r.floor
          FROM rent_checklists rc
          JOIN rooms r ON r.id = rc.roomId
          WHERE rc.roomId = ? AND rc.monthKey = ?
          ORDER BY rc.monthKey DESC
        `).all(req.user.roomId, requestedMonth)
      : db.prepare(`
          SELECT rc.*, r.roomName, r.roomCode, r.floor
          FROM rent_checklists rc
          JOIN rooms r ON r.id = rc.roomId
          WHERE rc.roomId = ?
          ORDER BY rc.monthKey DESC
          LIMIT 24
        `).all(req.user.roomId);

    const items = rows.map((row) => mapRentRow(db, row, now));
    return res.json({ monthKey, currentMonthKey, items });
  });

  // POST /api/rent/generate — Admin generates missing checklists for a month
  router.post('/generate', requireAdmin, (req, res) => {
    const now = Date.now();
    const rawMonth = String(req.body?.monthKey ?? '').trim();
    const monthKey = isValidMonthKey(rawMonth) ? rawMonth : getCurrentMonthKey(now);
    const includeEmpty = Boolean(req.body?.includeEmpty);
    const dueDay = Number.parseInt(req.body?.dueDay ?? '5', 10) || 5;

    const createdCount = ensureMonthlyRentChecklists(db, monthKey, { includeEmpty, dueDay, now });
    if (createdCount > 0) {
      wsHub?.broadcast({ type: 'rent_changed', monthKey });
    }
    return res.json({ monthKey, createdCount });
  });

  // PUT /api/rent/:id — Admin updates amount, dueDate, isPaid, or note
  router.put('/:id', requireAdmin, (req, res) => {
    const existing = db.prepare('SELECT * FROM rent_checklists WHERE id = ?').get(req.params.id);
    if (!existing) {
      return res.status(404).json({ error: 'Không tìm thấy mục tiền trọ.' });
    }

    const body = req.body || {};
    const now = Date.now();
    const amount = body.amount !== undefined
      ? Math.max(0, Number.parseInt(String(body.amount).replace(/[^0-9]/g, ''), 10) || 0)
      : existing.amount;
    const dueDate = body.dueDate !== undefined
      ? Math.max(0, Number(body.dueDate) || existing.dueDate)
      : existing.dueDate;
    const nextPaid = body.isPaid !== undefined ? (body.isPaid ? 1 : 0) : existing.isPaid;
    const paidAt = nextPaid ? (existing.isPaid ? existing.paidAt : now) : 0;
    const note = body.note !== undefined ? String(body.note).trim().slice(0, 500) : existing.note;

    const resetReminders = dueDate !== existing.dueDate;
    db.prepare(`
      UPDATE rent_checklists
      SET amount = ?, dueDate = ?, isPaid = ?, paidAt = ?, note = ?,
          remindedBeforeAt = ?, remindedDueAt = ?, remindedOverdueAt = ?, updatedAt = ?
      WHERE id = ?
    `).run(
      amount,
      dueDate,
      nextPaid,
      paidAt,
      note,
      resetReminders ? 0 : existing.remindedBeforeAt,
      resetReminders ? 0 : existing.remindedDueAt,
      resetReminders ? 0 : existing.remindedOverdueAt,
      now,
      existing.id
    );

    const updatedRow = db.prepare(`
      SELECT rc.*, r.roomName, r.roomCode, r.floor
      FROM rent_checklists rc
      JOIN rooms r ON r.id = rc.roomId
      WHERE rc.id = ?
    `).get(existing.id);

    wsHub?.broadcast({ type: 'rent_changed', roomId: existing.roomId, monthKey: existing.monthKey });
    return res.json({ item: mapRentRow(db, updatedRow, now) });
  });

  // POST /api/rent/:id/remind — Admin sends an immediate rent reminder notification to the room
  router.post('/:id/remind', requireAdmin, (req, res) => {
    const row = db.prepare(`
      SELECT rc.*, r.roomName
      FROM rent_checklists rc
      JOIN rooms r ON r.id = rc.roomId
      WHERE rc.id = ?
    `).get(req.params.id);

    if (!row) {
      return res.status(404).json({ error: 'Không tìm thấy mục tiền trọ.' });
    }

    const now = Date.now();
    const dueStr = new Date(row.dueDate).toLocaleDateString('vi-VN');
    const formattedAmount = Number(row.amount || 0).toLocaleString('vi-VN') + 'đ';
    const [yyyy, mm] = String(row.monthKey).split('-');
    const title = `Nhắc đóng tiền trọ tháng ${mm}/${yyyy} - ${row.roomName}`;
    const message = row.isPaid
      ? `${row.roomName} đã hoàn tất tiền trọ kỳ ${mm}/${yyyy} (${formattedAmount}).`
      : `Tiền trọ kỳ ${mm}/${yyyy} của ${row.roomName} là ${formattedAmount} (hạn đóng ${dueStr}). Vui lòng thanh toán đúng hạn.${row.note ? `\nGhi chú: ${row.note}` : ''}`;

    const notifId = 'notif-' + crypto.randomUUID().slice(0, 12);
    db.prepare(`
      INSERT INTO notifications (
        id, senderUid, senderName, targetScope, targetRoomId, targetUserId,
        title, message, imageBase64, category, createdAt
      ) VALUES (?, ?, ?, 'room', ?, '', ?, ?, '', 'rent', ?)
    `).run(notifId, req.user.uid, req.user.fullName || 'Chủ nhà', row.roomId, title, message, now);

    db.prepare('UPDATE rent_checklists SET remindedDueAt = ?, updatedAt = ? WHERE id = ?')
      .run(now, now, row.id);

    wsHub?.broadcast({
      type: 'notifications_changed',
      targetScope: 'room',
      targetRoomId: row.roomId,
      targetUserId: ''
    });

    return res.status(201).json({ ok: true, notificationId: notifId });
  });

  return router;
}
