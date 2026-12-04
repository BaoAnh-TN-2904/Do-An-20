import mqtt from 'mqtt';

function normalizeEsp32Key(esp32Id) {
  const clean = String(esp32Id ?? '')
    .trim()
    .toUpperCase()
    .replace(/[:\-\s]/g, '');
  return clean.length > 6 ? clean.slice(-6) : clean;
}

function parseSwitchState(payload) {
  const trimmed = String(payload ?? '').trim();
  if (!trimmed) return null;
  if (trimmed.startsWith('{')) {
    try {
      const obj = JSON.parse(trimmed);
      const st = obj.state;
      if (typeof st === 'number') return st === 1;
      if (typeof st === 'boolean') return st;
      if (typeof st === 'string') return st === '1' || st.toUpperCase() === 'ON';
      return false;
    } catch {
      return trimmed.includes('"state":1') || trimmed.includes('"state": 1');
    }
  }
  return trimmed === '1' || trimmed.toUpperCase() === 'ON';
}

function parseProvisionAck(payload) {
  const trimmed = String(payload ?? '').trim();
  if (!trimmed) return null;

  try {
    const json = JSON.parse(trimmed);
    const status = String(json.status || 'READY');
    if (status.toUpperCase() === 'REMOVED') return null;
    const isFailed = status.toUpperCase() === 'FAILED' || status.toUpperCase() === 'FULL';
    return {
      provisionStatus: isFailed ? 'FAILED' : 'READY',
      provisionMessage: isFailed ? String(json.message || 'ESP32 không thể khởi tạo chân GPIO.') : ''
    };
  } catch {
    if (trimmed.includes('FAILED') || trimmed.includes('FULL')) {
      return {
        provisionStatus: 'FAILED',
        provisionMessage: 'ESP32 không thể khởi tạo chân GPIO.'
      };
    }
    return { provisionStatus: 'READY', provisionMessage: '' };
  }
}

export function createMqttSyncService(db, mqttConfig, wsHub) {
  const prefix = mqttConfig.topicPrefix.endsWith('/')
    ? mqttConfig.topicPrefix
    : `${mqttConfig.topicPrefix}/`;
  const url = `mqtt://${mqttConfig.host}:${mqttConfig.port}`;

  let client = null;
  const smartStates = new Map();

  function upsertSmartState(rawId, patch) {
    const targetId = normalizeEsp32Key(rawId);
    if (!targetId) return null;

    const prev = smartStates.get(targetId) || {
      esp32Id: targetId,
      online: false,
      mode: 'Manual',
      brightness: 0,
      lastNonZeroBrightness: 80,
      targetLightPercent: 50,
      noPresenceOffSeconds: 10,
      noPresenceOffEnabled: true,
      nightAutoEnabled: false,
      webControlActive: false,
      ldrInDoor: 0,
      ldrOutDoor: 0,
      ldrInDoorPercent: 0,
      ldrOutDoorPercent: 0,
      presenceDetected: false,
      presenceSeconds: 0,
      movingTargetDetected: false,
      movingTargetSeconds: 0,
      updatedAt: 0
    };

    const nextBrightness = patch.brightness !== undefined
      ? Math.max(0, Math.min(100, Number(patch.brightness) || 0))
      : prev.brightness;
    const nextLastNonZero = nextBrightness > 0 ? nextBrightness : prev.lastNonZeroBrightness;

    const next = {
      ...prev,
      ...patch,
      esp32Id: targetId,
      brightness: nextBrightness,
      lastNonZeroBrightness: nextLastNonZero,
      updatedAt: Date.now()
    };
    smartStates.set(targetId, next);
    return next;
  }

  function start() {
    client = mqtt.connect(url, {
      clientId: `doan20_server_${Math.random().toString(16).slice(2, 10)}`,
      reconnectPeriod: 5000
    });

    client.on('connect', () => {
      console.log(`[MQTT] Connected to ${url}`);
      client.subscribe(`${prefix}+/device/+/state`);
      client.subscribe(`${prefix}+/device/+/ack`);
      client.subscribe(`${prefix}+/smart/status`);
    });

    client.on('error', (err) => {
      console.warn('[MQTT] Error:', err.message);
    });

    client.on('message', (topic, buffer) => {
      const payload = buffer.toString('utf8');
      if (!payload.trim()) return;

      const parts = topic.split('/');
      // Smart status: doan20/<targetId>/smart/status
      if (parts.length >= 4 && parts[2] === 'smart' && parts[3] === 'status') {
        const targetId = normalizeEsp32Key(parts[1]);
        try {
          const data = JSON.parse(payload);
          const patch = {
            online: data.online !== undefined ? Boolean(data.online) : true
          };
          if (typeof data.mode === 'string' && data.mode.trim()) patch.mode = data.mode.trim();
          if (data.brightness !== undefined) patch.brightness = Number(data.brightness) || 0;
          if (data.targetLightPercent !== undefined) {
            patch.targetLightPercent = Math.max(0, Math.min(100, Number(data.targetLightPercent) || 0));
          }
          if (data.noPresenceOffSeconds !== undefined) {
            patch.noPresenceOffSeconds = Math.max(1, Math.min(3600, Number(data.noPresenceOffSeconds) || 10));
          }
          if (data.noPresenceOffEnabled !== undefined) patch.noPresenceOffEnabled = Boolean(data.noPresenceOffEnabled);
          if (data.nightAutoEnabled !== undefined) patch.nightAutoEnabled = Boolean(data.nightAutoEnabled);
          if (data.webControlActive !== undefined) patch.webControlActive = Boolean(data.webControlActive);
          if (data.ldrInDoor !== undefined) patch.ldrInDoor = Number(data.ldrInDoor) || 0;
          if (data.ldrOutDoor !== undefined) patch.ldrOutDoor = Number(data.ldrOutDoor) || 0;
          patch.ldrInDoorPercent = data.ldrInDoorPercent !== undefined
            ? Math.max(0, Math.min(100, Number(data.ldrInDoorPercent) || 0))
            : Math.round((patch.ldrInDoor / 4095) * 100);
          patch.ldrOutDoorPercent = data.ldrOutDoorPercent !== undefined
            ? Math.max(0, Math.min(100, Number(data.ldrOutDoorPercent) || 0))
            : Math.round((patch.ldrOutDoor / 4095) * 100);
          if (data.presenceDetected !== undefined) patch.presenceDetected = Boolean(data.presenceDetected);
          if (data.presenceSeconds !== undefined) patch.presenceSeconds = Number(data.presenceSeconds) || 0;
          if (data.movingTargetDetected !== undefined) patch.movingTargetDetected = Boolean(data.movingTargetDetected);
          if (data.movingTargetSeconds !== undefined) patch.movingTargetSeconds = Number(data.movingTargetSeconds) || 0;

          const updated = upsertSmartState(targetId, patch);
          wsHub?.broadcast({ type: 'smart_room_updated', esp32Id: targetId, smartStatus: updated });
        } catch {
          // ignore malformed smart status
        }
        return;
      }

      // Expected: doan20/<targetId>/device/<deviceId>/<state|ack>
      if (parts.length < 5) return;
      const deviceId = parts[3];
      const action = parts[4];

      const existing = db.prepare('SELECT id, isOn, provisionStatus, roomId FROM devices WHERE id = ?').get(deviceId);
      if (!existing) return;

      if (action === 'state') {
        const isOn = parseSwitchState(payload);
        if (isOn === null) return;
        const nextVal = isOn ? 1 : 0;
        if (existing.isOn !== nextVal) {
          db.prepare('UPDATE devices SET isOn = ? WHERE id = ?').run(nextVal, deviceId);
          wsHub?.broadcast({ type: 'devices_changed', roomId: existing.roomId, deviceId });
        }
      } else if (action === 'ack') {
        const ack = parseProvisionAck(payload);
        if (!ack) return;
        db.prepare('UPDATE devices SET provisionStatus = ?, provisionMessage = ? WHERE id = ?')
          .run(ack.provisionStatus, ack.provisionMessage, deviceId);
        wsHub?.broadcast({ type: 'devices_changed', roomId: existing.roomId, deviceId });
      }
    });
  }

  function publishSwitch(targetId, deviceId, isOn, gpioPin = 0) {
    const normalized = normalizeEsp32Key(targetId);
    if (!client || !client.connected || !normalized) return false;
    const topic = `${prefix}${normalized}/device/${deviceId}/switch`;
    const body = { id: deviceId, state: isOn ? 1 : 0 };
    if (gpioPin > 0) body.gpio = gpioPin;
    client.publish(topic, JSON.stringify(body), { qos: 1 });
    return true;
  }

  function publishSmartCommand(esp32Id, command) {
    const normalized = normalizeEsp32Key(esp32Id);
    if (!normalized) return false;

    const patch = {};
    if (typeof command.mode === 'string') {
      const m = command.mode.trim().toLowerCase();
      patch.mode = m === 'auto2' ? 'Auto2' : m === 'auto' ? 'Auto' : 'Manual';
    }
    if (command.brightness !== undefined) patch.brightness = Number(command.brightness) || 0;
    if (command.targetLightPercent !== undefined) patch.targetLightPercent = Number(command.targetLightPercent) || 0;
    if (command.noPresenceOffSeconds !== undefined) patch.noPresenceOffSeconds = Number(command.noPresenceOffSeconds) || 10;
    if (command.noPresenceOffEnabled !== undefined) patch.noPresenceOffEnabled = Boolean(command.noPresenceOffEnabled);
    if (command.nightAutoEnabled !== undefined) patch.nightAutoEnabled = Boolean(command.nightAutoEnabled);
    if (command.power !== undefined) {
      const prev = smartStates.get(normalized);
      patch.mode = 'Manual';
      patch.brightness = command.power ? (prev?.lastNonZeroBrightness || 80) : 0;
    }

    const updated = upsertSmartState(normalized, patch);
    wsHub?.broadcast({ type: 'smart_room_updated', esp32Id: normalized, smartStatus: updated });

    if (!client || !client.connected) return false;
    const topic = `${prefix}${normalized}/smart/cmd`;
    client.publish(topic, JSON.stringify(command), { qos: 1 });
    return true;
  }

  function setSmartPower(esp32Id, isOn) {
    const normalized = normalizeEsp32Key(esp32Id);
    if (!normalized || !smartStates.has(normalized)) return false;
    return publishSmartCommand(normalized, { power: Boolean(isOn) });
  }

  function getSmartStatus(esp32Id) {
    const normalized = normalizeEsp32Key(esp32Id);
    if (!normalized) return null;
    return smartStates.get(normalized) || null;
  }

  function stop() {
    if (client) {
      try {
        client.end(true);
      } catch {
        // ignore
      }
      client = null;
    }
  }

  return {
    start,
    stop,
    publishSwitch,
    publishSmartCommand,
    setSmartPower,
    getSmartStatus
  };
}
