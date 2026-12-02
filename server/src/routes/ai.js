import express from 'express';
import { getAuthorizedDevicesForUser, mapRoomRow } from '../db/database.js';
import { analyzeItemImage, chatWithRoomContext, getAiStatusSummary } from '../services/aiService.js';

export function createAiRouter(db, { requireAuth, requireAdmin }) {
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

  // POST /api/ai/chat — Room/item Q&A with RBAC-scoped context injection
  router.post('/chat', requireAuth, async (req, res) => {
    try {
      const room = req.user.roomId
        ? mapRoomRow(db.prepare('SELECT * FROM rooms WHERE id = ?').get(req.user.roomId))
        : null;
      const devices = getAuthorizedDevicesForUser(db, req.user);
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
