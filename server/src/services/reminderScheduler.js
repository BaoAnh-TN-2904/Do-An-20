import crypto from 'node:crypto';
import { DAY_MS } from '../db/database.js';
import { ensureMonthlyRentChecklists, getCurrentMonthKey } from '../routes/rent.js';

function startOfDayMillis(ts) {
  const d = new Date(ts);
  d.setHours(0, 0, 0, 0);
  return d.getTime();
}

function insertSystemNotification(db, wsHub, { senderUid, targetScope, targetRoomId = '', targetUserId = '', title, message, category, now }) {
  const id = 'notif-' + crypto.randomUUID().slice(0, 12);
  db.prepare(`
    INSERT INTO notifications (
      id, senderUid, senderName, targetScope, targetRoomId, targetUserId,
      title, message, imageBase64, category, createdAt
    ) VALUES (?, ?, 'Hệ thống nhắc tự động', ?, ?, ?, ?, ?, '', ?, ?)
  `).run(id, senderUid || 'system', targetScope, targetRoomId, targetUserId, title, message, category, now);

  wsHub?.broadcast({
    type: 'notifications_changed',
    targetScope,
    targetRoomId,
    targetUserId
  });
  return id;
}

/**
 * Checks due/overdue monthly rent checklists and due/overdue device inspections,
 * generating deduplicated in-app notifications.
 */
export function runReminderSweep(db, wsHub = null, now = Date.now()) {
  const currentMonthKey = getCurrentMonthKey(now);
  ensureMonthlyRentChecklists(db, currentMonthKey, { now });

  const adminUser = db.prepare("SELECT uid FROM users WHERE role = 'admin' LIMIT 1").get();
  const senderUid = adminUser?.uid || 'system';

  let rentRemindersSent = 0;
  let inspectionRemindersSent = 0;

  // 1. Rent reminders for unpaid checklists in rooms that currently have tenants
  const unpaidRentRows = db.prepare(`
    SELECT rc.*, r.roomName
    FROM rent_checklists rc
    JOIN rooms r ON r.id = rc.roomId
    WHERE rc.isPaid = 0
      AND EXISTS (SELECT 1 FROM users u WHERE u.roomId = r.id AND u.role = 'user')
  `).all();

  for (const row of unpaidRentRows) {
    const dueDate = Number(row.dueDate || 0);
    if (dueDate <= 0) continue;

    const [yyyy, mm] = String(row.monthKey).split('-');
    const dueStr = new Date(dueDate).toLocaleDateString('vi-VN');
    const amountStr = Number(row.amount || 0).toLocaleString('vi-VN') + 'đ';
    const dueDayStart = startOfDayMillis(dueDate);
    const overdueStart = dueDayStart + DAY_MS;

    if (now >= overdueStart && Number(row.remindedOverdueAt || 0) === 0) {
      insertSystemNotification(db, wsHub, {
        senderUid,
        targetScope: 'room',
        targetRoomId: row.roomId,
        title: `Quá hạn tiền trọ tháng ${mm}/${yyyy} - ${row.roomName}`,
        message: `Tiền trọ tháng ${mm}/${yyyy} của ${row.roomName} (${amountStr}) đã quá hạn từ ngày ${dueStr}. Vui lòng thanh toán sớm.`,
        category: 'rent',
        now
      });
      db.prepare(`
        UPDATE rent_checklists
        SET remindedOverdueAt = ?,
            remindedDueAt = CASE WHEN remindedDueAt = 0 THEN ? ELSE remindedDueAt END,
            updatedAt = ?
        WHERE id = ?
      `).run(now, now, now, row.id);
      rentRemindersSent++;
    } else if (now >= dueDayStart && now < overdueStart && Number(row.remindedDueAt || 0) === 0) {
      insertSystemNotification(db, wsHub, {
        senderUid,
        targetScope: 'room',
        targetRoomId: row.roomId,
        title: `Đến hạn đóng tiền trọ tháng ${mm}/${yyyy} - ${row.roomName}`,
        message: `Hôm nay (${dueStr}) là hạn đóng tiền trọ tháng ${mm}/${yyyy} của ${row.roomName}: ${amountStr}.`,
        category: 'rent',
        now
      });
      db.prepare('UPDATE rent_checklists SET remindedDueAt = ?, updatedAt = ? WHERE id = ?')
        .run(now, now, row.id);
      rentRemindersSent++;
    } else if (now < dueDayStart && dueDate - now <= 3 * DAY_MS && Number(row.remindedBeforeAt || 0) === 0) {
      insertSystemNotification(db, wsHub, {
        senderUid,
        targetScope: 'room',
        targetRoomId: row.roomId,
        title: `Sắp đến hạn tiền trọ tháng ${mm}/${yyyy} - ${row.roomName}`,
        message: `Tiền trọ tháng ${mm}/${yyyy} của ${row.roomName} (${amountStr}) sẽ đến hạn vào ngày ${dueStr}.`,
        category: 'rent',
        now
      });
      db.prepare('UPDATE rent_checklists SET remindedBeforeAt = ?, updatedAt = ? WHERE id = ?')
        .run(now, now, row.id);
      rentRemindersSent++;
    }
  }

  // 2. Device periodic inspection reminders (within 3 days of due date or overdue)
  const dueDevices = db.prepare(`
    SELECT d.*, r.roomName
    FROM devices d
    LEFT JOIN rooms r ON r.id = d.roomId
    WHERE d.nextCheckAt > 0
      AND d.nextCheckAt <= ?
      AND d.inspectionRemindedForAt != d.nextCheckAt
  `).all(now + 3 * DAY_MS);

  for (const dev of dueDevices) {
    const dueStr = new Date(Number(dev.nextCheckAt)).toLocaleDateString('vi-VN');
    const isOverdue = now > Number(dev.nextCheckAt);
    const prefix = isOverdue ? 'Quá hạn kiểm tra định kỳ' : 'Đến hạn kiểm tra định kỳ';

    if (dev.ownerType === 'room') {
      if (!dev.roomId) continue;
      const hasTenant = db
        .prepare("SELECT 1 FROM users WHERE roomId = ? AND role = 'user' LIMIT 1")
        .get(dev.roomId);
      if (!hasTenant) continue;

      insertSystemNotification(db, wsHub, {
        senderUid,
        targetScope: 'room',
        targetRoomId: dev.roomId,
        title: `${prefix}: ${dev.name}`,
        message: `${dev.name} (${dev.roomName || 'Phòng'}) ${isOverdue ? 'đã quá hạn' : 'sắp đến hạn'} kiểm tra định kỳ (hạn ${dueStr}). Vui lòng kiểm tra và đánh dấu checklist.`,
        category: 'maintenance',
        now
      });
    } else {
      if (!dev.userId) continue;
      insertSystemNotification(db, wsHub, {
        senderUid,
        targetScope: 'user',
        targetUserId: dev.userId,
        title: `${prefix}: ${dev.name}`,
        message: `Đồ cá nhân "${dev.name}" ${isOverdue ? 'đã quá hạn' : 'sắp đến hạn'} kiểm tra định kỳ (hạn ${dueStr}).`,
        category: 'maintenance',
        now
      });
    }

    db.prepare('UPDATE devices SET inspectionRemindedForAt = ? WHERE id = ?')
      .run(dev.nextCheckAt, dev.id);
    inspectionRemindersSent++;
  }

  return { rentRemindersSent, inspectionRemindersSent };
}

export function startReminderScheduler(db, wsHub, intervalMs = 60 * 60 * 1000) {
  try {
    runReminderSweep(db, wsHub);
  } catch (err) {
    console.error('[ReminderScheduler] Initial sweep failed:', err);
  }

  const timer = setInterval(() => {
    try {
      runReminderSweep(db, wsHub);
    } catch (err) {
      console.error('[ReminderScheduler] Periodic sweep failed:', err);
    }
  }, intervalMs);

  if (typeof timer.unref === 'function') {
    timer.unref();
  }

  return {
    stop() {
      clearInterval(timer);
    }
  };
}
