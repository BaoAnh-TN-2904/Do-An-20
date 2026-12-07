import crypto from 'node:crypto';
import express from 'express';
import {
  addMonthsMillis,
  getAuthorizedDevicesForUser,
  getEffectiveInspectionCycleMonths,
  mapDeviceRow,
  parseFlexibleTimestamp
} from '../db/database.js';

function normalizeCategoryKey(raw) {
  const value = String(raw ?? '').trim().toLowerCase();
  if (value === 'điện tử' || value === 'electronics' || value === 'electronic') return 'electronics';
  if (value === 'nội thất' || value === 'furniture') return 'furniture';
  if (value === 'đồ dùng cá nhân' || value === 'personal_items') return 'personal_items';
  if (value === 'khác' || value === 'other') return 'other';
  return value || 'other';
}

function isElectronicCategory(category) {
  return normalizeCategoryKey(category) === 'electronics';
}

function checkGpioCollision(db, roomId, gpioPin, excludeDeviceId = null) {
  if (!roomId || !gpioPin || gpioPin <= 0) return null;
  const sql = excludeDeviceId
    ? `SELECT id, name, ownerType FROM devices
       WHERE roomId = ? AND gpioPin = ? AND id != ?
       AND LOWER(category) IN ('electronics', 'electronic', 'điện tử')`
    : `SELECT id, name, ownerType FROM devices
       WHERE roomId = ? AND gpioPin = ?
       AND LOWER(category) IN ('electronics', 'electronic', 'điện tử')`;

  return excludeDeviceId
    ? db.prepare(sql).get(roomId, gpioPin, excludeDeviceId)
    : db.prepare(sql).get(roomId, gpioPin);
}

function canUserAccessDevice(user, device) {
  if (user.role === 'admin') {
    return device.ownerType === 'room';
  }
  if (device.ownerType === 'room') {
    return Boolean(user.roomId) && device.roomId === user.roomId;
  }
  return device.ownerType === 'personal' && device.userId === user.uid;
}

function canUserMutateDevice(user, device) {
  if (user.role === 'admin') {
    return device.ownerType === 'room';
  }
  return device.ownerType === 'personal' && device.userId === user.uid;
}

export function createDevicesRouter(db, wsHub, { requireAuth }) {
  const router = express.Router();
  router.use(requireAuth);

  // GET /api/devices
  router.get('/', (req, res) => {
    const roomIdFilter = String(req.query.roomId ?? '').trim();
    const devices = getAuthorizedDevicesForUser(db, req.user, roomIdFilter);
    return res.json({ devices });
  });

  // GET /api/devices/inspections/checklist — Periodic inspection checklist sorted by urgency
  router.get('/inspections/checklist', (req, res) => {
    const roomIdFilter = String(req.query.roomId ?? '').trim();
    const stateFilter = String(req.query.state ?? '').trim().toLowerCase();
    const allDevices = getAuthorizedDevicesForUser(db, req.user, roomIdFilter)
      .sort((a, b) => (a.nextCheckAt || 0) - (b.nextCheckAt || 0));

    const summary = {
      total: allDevices.length,
      overdueCount: allDevices.filter((d) => d.inspectionState === 'overdue').length,
      dueSoonCount: allDevices.filter((d) => d.inspectionState === 'due_soon').length,
      okCount: allDevices.filter((d) => d.inspectionState === 'ok').length
    };

    const items = stateFilter && ['overdue', 'due_soon', 'ok'].includes(stateFilter)
      ? allDevices.filter((d) => d.inspectionState === stateFilter)
      : allDevices;

    return res.json({ items, summary });
  });

  // GET /api/devices/:id
  router.get('/:id', (req, res) => {
    const device = db.prepare(`
      SELECT d.*, r.roomName AS roomName
      FROM devices d
      LEFT JOIN rooms r ON d.roomId = r.id
      WHERE d.id = ?
    `).get(req.params.id);
    if (!device) {
      return res.status(404).json({ error: 'Không tìm thấy thiết bị/vật dụng.' });
    }
    if (!canUserAccessDevice(req.user, device)) {
      return res.status(403).json({ error: 'Bạn không có quyền xem vật dụng này.' });
    }
    return res.json({ device: mapDeviceRow(device) });
  });

  // POST /api/devices
  router.post('/', (req, res) => {
    const body = req.body || {};
    const name = String(body.name ?? '').trim();
    if (!name) {
      return res.status(400).json({ error: 'Vui lòng nhập tên vật dụng.' });
    }

    const category = normalizeCategoryKey(body.category);
    const isElectronic = isElectronicCategory(category);
    const gpioPin = isElectronic ? Math.max(0, Number.parseInt(body.gpioPin ?? '0', 10) || 0) : 0;

    let ownerType;
    let roomId;
    const userId = req.user.uid;

    if (req.user.role === 'admin') {
      ownerType = 'room';
      roomId = String(body.roomId ?? '').trim();
      if (!roomId) {
        return res.status(400).json({ error: 'Vui lòng chọn phòng cho tài sản phòng.' });
      }
      const roomExists = db.prepare('SELECT id FROM rooms WHERE id = ?').get(roomId);
      if (!roomExists) {
        return res.status(404).json({ error: 'Phòng được chọn không tồn tại.' });
      }
    } else {
      // Tenant can ONLY add personal items; roomId automatically inherits from user's assigned room
      ownerType = 'personal';
      roomId = req.user.roomId || '';
    }

    if (isElectronic && gpioPin > 0) {
      const collision = checkGpioCollision(db, roomId, gpioPin);
      if (collision) {
        return res.status(409).json({
          error: `Chân GPIO ${gpioPin} đã được thiết bị "${collision.name}" sử dụng trong phòng này!`
        });
      }
    }

    const id = String(body.id ?? '').trim() || crypto.randomUUID();
    const status = String(body.status ?? 'active').trim().toLowerCase() === 'broken' ? 'broken' : 'active';
    const imageBase64 = String(body.imageBase64 ?? '');
    const note = String(body.note ?? '').trim();
    const createdAt = String(body.createdAt ?? '').trim() || String(Date.now());
    const purchaseDate = String(body.purchaseDate ?? '').trim() || String(Date.now());
    const purchasePrice = String(body.purchasePrice ?? '0').replace(/[^0-9]/g, '') || '0';
    const isOn = body.isOn ? 1 : 0;
    const provisionStatus = String(body.provisionStatus ?? (isElectronic && gpioPin > 0 ? 'PENDING' : 'NONE'));
    const provisionMessage = String(body.provisionMessage ?? '');
    const inspectionCycleMonths = Math.max(0, Number.parseInt(body.inspectionCycleMonths ?? '0', 10) || 0);
    const effectiveCycle = getEffectiveInspectionCycleMonths(category, inspectionCycleMonths);
    const baseMs = parseFlexibleTimestamp(purchaseDate) || parseFlexibleTimestamp(createdAt) || Date.now();
    const explicitNextCheck = Number(body.nextCheckAt || 0);
    const nextCheckAt = explicitNextCheck > 0 ? explicitNextCheck : addMonthsMillis(baseMs, effectiveCycle);

    db.prepare(`
      INSERT INTO devices (
        id, devicedId, roomId, userId, ownerType, name, category, gpioPin,
        imageBase64, note, purchaseDate, purchasePrice, status, isOn,
        provisionStatus, provisionMessage, createdAt,
        inspectionCycleMonths, lastCheckedAt, nextCheckAt, lastCheckNote, lastCheckedByName, inspectionRemindedForAt
      ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0, ?, '', '', 0)
    `).run(
      id, id, roomId, userId, ownerType, name, category, gpioPin,
      imageBase64, note, purchaseDate, purchasePrice, status, isOn,
      provisionStatus, provisionMessage, createdAt,
      inspectionCycleMonths, nextCheckAt
    );

    const created = db.prepare(`
      SELECT d.*, r.roomName AS roomName
      FROM devices d
      LEFT JOIN rooms r ON d.roomId = r.id
      WHERE d.id = ?
    `).get(id);
    wsHub?.broadcast({ type: 'devices_changed', roomId, deviceId: id });
    if (ownerType === 'room') wsHub?.broadcast({ type: 'rooms_changed', roomId });

    return res.status(201).json({ device: mapDeviceRow(created) });
  });

  // PUT /api/devices/:id
  router.put('/:id', (req, res) => {
    const existing = db.prepare('SELECT * FROM devices WHERE id = ?').get(req.params.id);
    if (!existing) {
      return res.status(404).json({ error: 'Không tìm thấy vật dụng.' });
    }
    if (!canUserMutateDevice(req.user, existing)) {
      return res.status(403).json({
        error: req.user.role === 'admin'
          ? 'Chủ nhà không được chỉnh sửa đồ cá nhân của người thuê.'
          : 'Người thuê không được sửa tài sản chung của phòng.'
      });
    }

    const body = req.body || {};
    const name = String(body.name ?? existing.name).trim();
    if (!name) {
      return res.status(400).json({ error: 'Tên vật dụng không được để trống.' });
    }

    const category = body.category !== undefined ? normalizeCategoryKey(body.category) : existing.category;
    const isElectronic = isElectronicCategory(category);
    const gpioPin = isElectronic
      ? Math.max(0, Number.parseInt(body.gpioPin ?? existing.gpioPin, 10) || 0)
      : 0;

    if (isElectronic && gpioPin > 0) {
      const collision = checkGpioCollision(db, existing.roomId, gpioPin, existing.id);
      if (collision) {
        return res.status(409).json({
          error: `Chân GPIO ${gpioPin} đã được thiết bị "${collision.name}" sử dụng trong phòng này!`
        });
      }
    }

    const imageBase64 = body.imageBase64 !== undefined ? String(body.imageBase64) : existing.imageBase64;
    const note = body.note !== undefined ? String(body.note).trim() : existing.note;
    const rawPurchaseDate = body.purchaseDate !== undefined ? String(body.purchaseDate).trim() : existing.purchaseDate;
    const purchaseDate = rawPurchaseDate || existing.purchaseDate || String(Date.now());
    const purchasePrice = body.purchasePrice !== undefined
      ? (String(body.purchasePrice).replace(/[^0-9]/g, '') || '0')
      : existing.purchasePrice;
    const status = body.status !== undefined
      ? (String(body.status).trim().toLowerCase() === 'broken' ? 'broken' : 'active')
      : existing.status;
    const provisionStatus = body.provisionStatus !== undefined
      ? String(body.provisionStatus)
      : (isElectronic && gpioPin > 0 ? existing.provisionStatus : 'NONE');
    const provisionMessage = body.provisionMessage !== undefined
      ? String(body.provisionMessage)
      : existing.provisionMessage;
    const inspectionCycleMonths = body.inspectionCycleMonths !== undefined
      ? Math.max(0, Number.parseInt(body.inspectionCycleMonths ?? '0', 10) || 0)
      : Number(existing.inspectionCycleMonths || 0);
    let nextCheckAt = Number(existing.nextCheckAt || 0);
    const purchaseDateChanged = body.purchaseDate !== undefined && purchaseDate !== existing.purchaseDate;
    if (body.nextCheckAt !== undefined && Number(body.nextCheckAt) > 0) {
      nextCheckAt = Number(body.nextCheckAt);
    } else if (
      nextCheckAt === 0 ||
      (Number(existing.lastCheckedAt || 0) === 0 && purchaseDateChanged) ||
      (inspectionCycleMonths === 0 && isElectronicCategory(category) !== isElectronicCategory(existing.category)) ||
      (body.inspectionCycleMonths !== undefined && inspectionCycleMonths !== Number(existing.inspectionCycleMonths || 0))
    ) {
      const effectiveCycle = getEffectiveInspectionCycleMonths(category, inspectionCycleMonths);
      const baseMs = Number(existing.lastCheckedAt || 0)
        || parseFlexibleTimestamp(purchaseDate)
        || parseFlexibleTimestamp(existing.createdAt)
        || Date.now();
      nextCheckAt = addMonthsMillis(baseMs, effectiveCycle);
    }

    db.prepare(`
      UPDATE devices
      SET name = ?, category = ?, gpioPin = ?, imageBase64 = ?, note = ?,
          purchaseDate = ?, purchasePrice = ?, status = ?, provisionStatus = ?, provisionMessage = ?,
          inspectionCycleMonths = ?, nextCheckAt = ?
      WHERE id = ?
    `).run(
      name, category, gpioPin, imageBase64, note,
      purchaseDate, purchasePrice, status, provisionStatus, provisionMessage,
      inspectionCycleMonths, nextCheckAt,
      existing.id
    );

    const updated = db.prepare(`
      SELECT d.*, r.roomName AS roomName
      FROM devices d
      LEFT JOIN rooms r ON d.roomId = r.id
      WHERE d.id = ?
    `).get(existing.id);
    wsHub?.broadcast({ type: 'devices_changed', roomId: existing.roomId, deviceId: existing.id });
    if (existing.ownerType === 'room') wsHub?.broadcast({ type: 'rooms_changed', roomId: existing.roomId });

    return res.json({ device: mapDeviceRow(updated) });
  });

  // PATCH /api/devices/:id/toggle — power ON/OFF
  router.patch('/:id/toggle', (req, res) => {
    const existing = db.prepare('SELECT * FROM devices WHERE id = ?').get(req.params.id);
    if (!existing) {
      return res.status(404).json({ error: 'Không tìm thấy thiết bị.' });
    }
    if (!canUserAccessDevice(req.user, existing)) {
      return res.status(403).json({ error: 'Bạn không có quyền điều khiển thiết bị này.' });
    }

    const isOn = req.body?.isOn ? 1 : 0;
    db.prepare('UPDATE devices SET isOn = ? WHERE id = ?').run(isOn, existing.id);

    const updated = db.prepare('SELECT * FROM devices WHERE id = ?').get(existing.id);
    wsHub?.broadcast({ type: 'devices_changed', roomId: existing.roomId, deviceId: existing.id });
    if (existing.ownerType === 'room') wsHub?.broadcast({ type: 'rooms_changed', roomId: existing.roomId });

    return res.json({ device: mapDeviceRow(updated) });
  });

  // PATCH /api/devices/:id/status — active/broken (tenants can report broken on shared room items)
  router.patch('/:id/status', (req, res) => {
    const existing = db.prepare('SELECT * FROM devices WHERE id = ?').get(req.params.id);
    if (!existing) {
      return res.status(404).json({ error: 'Không tìm thấy vật dụng.' });
    }
    if (!canUserAccessDevice(req.user, existing)) {
      return res.status(403).json({ error: 'Bạn không có quyền cập nhật trạng thái vật dụng này.' });
    }

    const nextStatus = String(req.body?.status ?? '').trim().toLowerCase() === 'broken' ? 'broken' : 'active';
    const nextNote = req.body?.note !== undefined ? String(req.body.note).trim() : existing.note;

    db.prepare('UPDATE devices SET status = ?, note = ? WHERE id = ?')
      .run(nextStatus, nextNote, existing.id);

    const updated = db.prepare('SELECT * FROM devices WHERE id = ?').get(existing.id);
    wsHub?.broadcast({ type: 'devices_changed', roomId: existing.roomId, deviceId: existing.id });
    if (existing.ownerType === 'room') wsHub?.broadcast({ type: 'rooms_changed', roomId: existing.roomId });

    return res.json({ device: mapDeviceRow(updated) });
  });

  // PATCH /api/devices/:id/provision — update ESP32 GPIO provisioning ACK status
  router.patch('/:id/provision', (req, res) => {
    const existing = db.prepare('SELECT * FROM devices WHERE id = ?').get(req.params.id);
    if (!existing) {
      return res.status(404).json({ error: 'Không tìm thấy thiết bị.' });
    }
    if (!canUserAccessDevice(req.user, existing)) {
      return res.status(403).json({ error: 'Không có quyền cập nhật trạng thái ESP32.' });
    }

    const provisionStatus = String(req.body?.provisionStatus ?? existing.provisionStatus);
    const provisionMessage = String(req.body?.provisionMessage ?? '');

    db.prepare('UPDATE devices SET provisionStatus = ?, provisionMessage = ? WHERE id = ?')
      .run(provisionStatus, provisionMessage, existing.id);

    const updated = db.prepare('SELECT * FROM devices WHERE id = ?').get(existing.id);
    wsHub?.broadcast({ type: 'devices_changed', roomId: existing.roomId, deviceId: existing.id });
    return res.json({ device: mapDeviceRow(updated) });
  });

  // GET /api/devices/:id/inspections — History of periodic checks for a device
  router.get('/:id/inspections', (req, res) => {
    const existing = db.prepare(`
      SELECT d.*, r.roomName AS roomName
      FROM devices d
      LEFT JOIN rooms r ON d.roomId = r.id
      WHERE d.id = ?
    `).get(req.params.id);
    if (!existing) {
      return res.status(404).json({ error: 'Không tìm thấy vật dụng.' });
    }
    if (!canUserAccessDevice(req.user, existing)) {
      return res.status(403).json({ error: 'Bạn không có quyền xem lịch sử kiểm tra vật dụng này.' });
    }

    const history = db.prepare(`
      SELECT * FROM device_inspections
      WHERE deviceId = ?
      ORDER BY checkedAt DESC
      LIMIT 30
    `).all(existing.id).map((h) => ({
      id: h.id,
      deviceId: h.deviceId,
      roomId: h.roomId || '',
      checkedByUid: h.checkedByUid,
      checkedByName: h.checkedByName || '',
      checkedByRole: h.checkedByRole || 'user',
      resultStatus: h.resultStatus,
      note: h.note || '',
      checkedAt: Number(h.checkedAt || 0),
      nextCheckAt: Number(h.nextCheckAt || 0)
    }));

    return res.json({ device: mapDeviceRow(existing), history });
  });

  // POST /api/devices/:id/inspect — Log periodic check (Admin: any room asset; User: own room + personal items)
  router.post('/:id/inspect', (req, res) => {
    const existing = db.prepare('SELECT * FROM devices WHERE id = ?').get(req.params.id);
    if (!existing) {
      return res.status(404).json({ error: 'Không tìm thấy vật dụng.' });
    }
    if (!canUserAccessDevice(req.user, existing)) {
      return res.status(403).json({ error: 'Bạn không có quyền kiểm tra vật dụng của phòng khác.' });
    }

    const body = req.body || {};
    const now = Date.now();
    const checkedAt = Number(body.checkedAt) > 0 ? Number(body.checkedAt) : now;
    const resultStatus = String(body.resultStatus ?? 'active').trim().toLowerCase() === 'broken' ? 'broken' : 'active';
    const note = String(body.note ?? '').trim().slice(0, 500);

    const inspectionCycleMonths = body.inspectionCycleMonths !== undefined
      ? Math.max(0, Number.parseInt(body.inspectionCycleMonths ?? '0', 10) || 0)
      : Number(existing.inspectionCycleMonths || 0);
    const effectiveCycle = getEffectiveInspectionCycleMonths(existing.category, inspectionCycleMonths);
    const explicitNextCheck = Number(body.nextCheckAt || 0);
    const nextCheckAt = explicitNextCheck > 0 ? explicitNextCheck : addMonthsMillis(checkedAt, effectiveCycle);

    const inspectionId = 'insp-' + crypto.randomUUID().slice(0, 12);
    db.prepare(`
      INSERT INTO device_inspections (
        id, deviceId, roomId, checkedByUid, checkedByName, checkedByRole,
        resultStatus, note, checkedAt, nextCheckAt
      ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
    `).run(
      inspectionId,
      existing.id,
      existing.roomId || '',
      req.user.uid,
      req.user.fullName || (req.user.role === 'admin' ? 'Chủ nhà' : 'Người thuê'),
      req.user.role,
      resultStatus,
      note,
      checkedAt,
      nextCheckAt
    );

    db.prepare(`
      UPDATE devices
      SET status = ?,
          inspectionCycleMonths = ?,
          lastCheckedAt = ?,
          nextCheckAt = ?,
          lastCheckNote = ?,
          lastCheckedByName = ?,
          inspectionRemindedForAt = 0
      WHERE id = ?
    `).run(
      resultStatus,
      inspectionCycleMonths,
      checkedAt,
      nextCheckAt,
      note,
      req.user.fullName || '',
      existing.id
    );

    const updated = db.prepare(`
      SELECT d.*, r.roomName AS roomName
      FROM devices d
      LEFT JOIN rooms r ON d.roomId = r.id
      WHERE d.id = ?
    `).get(existing.id);

    wsHub?.broadcast({ type: 'devices_changed', roomId: existing.roomId, deviceId: existing.id });
    if (existing.ownerType === 'room') wsHub?.broadcast({ type: 'rooms_changed', roomId: existing.roomId });

    return res.status(201).json({
      device: mapDeviceRow(updated),
      inspection: {
        id: inspectionId,
        deviceId: existing.id,
        roomId: existing.roomId || '',
        checkedByUid: req.user.uid,
        checkedByName: req.user.fullName || '',
        checkedByRole: req.user.role,
        resultStatus,
        note,
        checkedAt,
        nextCheckAt
      }
    });
  });

  // PATCH /api/devices/:id/inspection-schedule — Adjust cycle or next check date
  router.patch('/:id/inspection-schedule', (req, res) => {
    const existing = db.prepare('SELECT * FROM devices WHERE id = ?').get(req.params.id);
    if (!existing) {
      return res.status(404).json({ error: 'Không tìm thấy vật dụng.' });
    }
    if (!canUserAccessDevice(req.user, existing)) {
      return res.status(403).json({ error: 'Bạn không có quyền sửa lịch kiểm tra vật dụng của phòng khác.' });
    }

    const body = req.body || {};
    const inspectionCycleMonths = body.inspectionCycleMonths !== undefined
      ? Math.max(0, Number.parseInt(body.inspectionCycleMonths ?? '0', 10) || 0)
      : Number(existing.inspectionCycleMonths || 0);
    const effectiveCycle = getEffectiveInspectionCycleMonths(existing.category, inspectionCycleMonths);
    const baseMs = Number(existing.lastCheckedAt || 0)
      || parseFlexibleTimestamp(existing.purchaseDate)
      || parseFlexibleTimestamp(existing.createdAt)
      || Date.now();
    const nextCheckAt = Number(body.nextCheckAt) > 0
      ? Number(body.nextCheckAt)
      : addMonthsMillis(baseMs, effectiveCycle);

    db.prepare(`
      UPDATE devices
      SET inspectionCycleMonths = ?, nextCheckAt = ?, inspectionRemindedForAt = 0
      WHERE id = ?
    `).run(inspectionCycleMonths, nextCheckAt, existing.id);

    const updated = db.prepare(`
      SELECT d.*, r.roomName AS roomName
      FROM devices d
      LEFT JOIN rooms r ON d.roomId = r.id
      WHERE d.id = ?
    `).get(existing.id);

    wsHub?.broadcast({ type: 'devices_changed', roomId: existing.roomId, deviceId: existing.id });
    return res.json({ device: mapDeviceRow(updated) });
  });

  // DELETE /api/devices/:id
  router.delete('/:id', (req, res) => {
    const existing = db.prepare('SELECT * FROM devices WHERE id = ?').get(req.params.id);
    if (!existing) {
      return res.status(404).json({ error: 'Không tìm thấy vật dụng.' });
    }
    if (!canUserMutateDevice(req.user, existing)) {
      return res.status(403).json({
        error: req.user.role === 'admin'
          ? 'Chủ nhà không được xóa đồ cá nhân của người thuê.'
          : 'Người thuê không được xóa tài sản chung của phòng.'
      });
    }

    db.prepare('DELETE FROM devices WHERE id = ?').run(existing.id);
    wsHub?.broadcast({ type: 'devices_changed', roomId: existing.roomId, deviceId: existing.id });
    if (existing.ownerType === 'room') wsHub?.broadcast({ type: 'rooms_changed', roomId: existing.roomId });

    return res.json({ deleted: true });
  });

  return router;
}
