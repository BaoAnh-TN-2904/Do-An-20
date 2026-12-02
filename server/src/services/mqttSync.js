import mqtt from 'mqtt';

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

  function start() {
    client = mqtt.connect(url, {
      clientId: `doan20_server_${Math.random().toString(16).slice(2, 10)}`,
      reconnectPeriod: 5000
    });

    client.on('connect', () => {
      console.log(`[MQTT] Connected to ${url}`);
      client.subscribe(`${prefix}+/device/+/state`);
      client.subscribe(`${prefix}+/device/+/ack`);
    });

    client.on('error', (err) => {
      console.warn('[MQTT] Error:', err.message);
    });

    client.on('message', (topic, buffer) => {
      const payload = buffer.toString('utf8');
      if (!payload.trim()) return;

      const parts = topic.split('/');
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
    if (!client || !client.connected || !targetId) return false;
    const topic = `${prefix}${targetId}/device/${deviceId}/switch`;
    const body = { id: deviceId, state: isOn ? 1 : 0 };
    if (gpioPin > 0) body.gpio = gpioPin;
    client.publish(topic, JSON.stringify(body), { qos: 1 });
    return true;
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

  return { start, stop, publishSwitch };
}
