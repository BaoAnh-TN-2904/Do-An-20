import express from 'express';
import { getAuthorizedDevicesForUser, mapRoomRow, mapUserRow } from '../db/database.js';
import { analyzeItemImage, chatWithRoomContext, getAiStatusSummary } from '../services/aiService.js';

function loadAdminPropertyContext(db, focusedRoomId = '', mqttSync = null) {
  const roomRows = db.prepare('SELECT * FROM rooms ORDER BY roomName ASC').all();
  const tenantRows = db.prepare(`
    SELECT uid, fullName, email, phone, role, roomId, moveInDate, userCode, createdAt
    FROM users
    WHERE role = 'user'
    ORDER BY fullName ASC
  `).all();

  const occupantsByRoom = new Map();
  const unassignedUsers = [];

  for (const row of tenantRows) {
    const mapped = mapUserRow(row);
    if (mapped.roomId) {
      if (!occupantsByRoom.has(mapped.roomId)) {
        occupantsByRoom.set(mapped.roomId, []);
      }
      occupantsByRoom.get(mapped.roomId).push(mapped);
    } else {
      unassignedUsers.push(mapped);
    }
  }

  const rooms = roomRows.map((row) => {
    const room = mapRoomRow(row);
    return {
      ...room,
      occupants: occupantsByRoom.get(room.id) || [],
      smartStatus: mqttSync?.getSmartStatus?.(room.esp32Id) || null
    };
  });

  const focusedRoom = focusedRoomId
    ? rooms.find((r) => r.id === focusedRoomId) || null
    : null;

  return { rooms, unassignedUsers, focusedRoom };
}

export function createAiRouter(db, { requireAuth, requireAdmin }, mqttSync = null) {
  const router = express.Router();

  // GET /api/ai/status — Admin views configured AI models/URLs from .env.ai (keys masked)
  router.get('/status', requireAuth, requireAdmin, (_req, res) => {
    return res.json(getAiStatusSummary());
  });

  // POST /api/ai/analyze-item — Analyze item photo using configured AI providers
  router.post('/analyze-item', requireAuth, async (req, res) => {
    try {
      const analysis = await analyzeItemImage(req.body?.imageBase64);
      return res.json(analysis);
    } catch (error) {
      const status = error.statusCode || 500;
      return res.status(status).json({
        code: error.code || 'AI_ERROR',
        error: error.message
      });
    }
  });

  // POST /api/ai/chat — Room/property Q&A with RBAC-scoped context injection
  router.post('/chat', requireAuth, async (req, res) => {
    try {
      const devices = getAuthorizedDevicesForUser(db, req.user);

      if (req.user.role === 'admin') {
        const focusedRoomId = String(req.body?.roomId ?? '').trim();
        const { rooms, unassignedUsers, focusedRoom } = loadAdminPropertyContext(db, focusedRoomId, mqttSync);
        const response = await chatWithRoomContext({
          user: req.user,
          room: focusedRoom,
          rooms,
          unassignedUsers,
          devices,
          message: req.body?.message,
          history: req.body?.history
        });
        return res.json(response);
      }

      const room = req.user.roomId
        ? mapRoomRow(db.prepare('SELECT * FROM rooms WHERE id = ?').get(req.user.roomId))
        : null;
      const response = await chatWithRoomContext({
        user: req.user,
        room,
        devices,
        message: req.body?.message,
        history: req.body?.history
      });
      return res.json(response);
    } catch (error) {
      const status = error.statusCode || 500;
      return res.status(status).json({
        code: error.code || 'AI_ERROR',
        error: error.message
      });
    }
  });

  return router;
}
