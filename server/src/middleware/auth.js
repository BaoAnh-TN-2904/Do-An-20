import jwt from 'jsonwebtoken';
import { getUserWithRoom } from '../db/database.js';

export function signToken(user, jwtSecret) {
  return jwt.sign(
    {
      uid: user.uid,
      role: user.role === 'admin' ? 'admin' : 'user'
    },
    jwtSecret,
    { expiresIn: '30d' }
  );
}

export function verifyToken(token, jwtSecret) {
  return jwt.verify(token, jwtSecret);
}

export function createAuthMiddleware(db, jwtSecret) {
  function requireAuth(req, res, next) {
    const header = req.headers.authorization || '';
    const token = header.startsWith('Bearer ') ? header.slice(7).trim() : '';
    if (!token) {
      return res.status(401).json({ error: 'Chưa đăng nhập hoặc thiếu token xác thực.' });
    }

    try {
      const payload = verifyToken(token, jwtSecret);
      const user = getUserWithRoom(db, payload.uid);
      if (!user) {
        return res.status(401).json({ error: 'Tài khoản không tồn tại hoặc đã bị xóa.' });
      }
      req.user = user;
      return next();
    } catch {
      return res.status(401).json({ error: 'Phiên đăng nhập đã hết hạn hoặc không hợp lệ.' });
    }
  }

  function requireAdmin(req, res, next) {
    if (!req.user || req.user.role !== 'admin') {
      return res.status(403).json({ error: 'Chỉ tài khoản Chủ nhà (admin) mới có quyền thực hiện.' });
    }
    return next();
  }

  return { requireAuth, requireAdmin };
}
