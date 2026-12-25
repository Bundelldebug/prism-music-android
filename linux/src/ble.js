'use strict';
const crypto = require('node:crypto');
const { sleep } = require('./util');

// the radio format shared with the Android, Wear OS and Windows versions
const COMPANY = 0x7052;
const VERSION = 2;
const SERVICE = '70726973-6d00-4f76-8001-000000000001';
const WRITE_TO = '70726973-6d00-4f76-8001-000000000002';
const NOTIFY_FROM = '70726973-6d00-4f76-8001-000000000003';
const PC_FORM = 3 << 3;
const PLAYING = 1;
const WAKE = 2;
const GATT_READY = 4;
const CHUNK = 180;
const LISTEN_FOR = 5000;
const LISTEN_EVERY = 60000;

const ADAPTER = 'org.bluez.Adapter1';
const DEVICE = 'org.bluez.Device1';
const CHARACTERISTIC = 'org.bluez.GattCharacteristic1';
const GATT_MANAGER = 'org.bluez.GattManager1';
const ADVERTISER = 'org.bluez.LEAdvertisingManager1';
const GATT_APP_PATH = '/com/prism/gatt';
const GATT_SVC_PATH = '/com/prism/gatt/service0';
const GATT_WRITE_PATH = '/com/prism/gatt/service0/char_write';
const GATT_NOTIFY_PATH = '/com/prism/gatt/service0/char_notify';
const ADV_PATH = '/com/prism/advertisement';

const within = (promise, ms) => Promise.race([promise, sleep(ms).then(() => { throw new Error('Bluetooth timed out'); })]);

/** Encodes the 14-byte Prism BLE advert payload (key tag, device hash, flags, version). */
function encodePayload(tag, deviceId, opts = {}) {
  const tagBuf = Buffer.alloc(8);
  if (tag && tag.length >= 16) Buffer.from(tag.slice(0, 16), 'hex').copy(tagBuf);
  const hash = crypto.createHash('sha256').update(String(deviceId || '')).digest();
  let flags = PC_FORM;
  if (opts.playing) flags |= PLAYING;
  if (opts.wake) flags |= WAKE;
  if (opts.gattReady) flags |= GATT_READY;
  return Buffer.concat([tagBuf, hash.subarray(0, 4), Buffer.from([flags, VERSION])]);
}

function wakePayload(tag, deviceId) {
  return encodePayload(tag, deviceId, { wake: true });
}

function decodeAdvert(data) {
  const buf = Buffer.isBuffer(data) ? data : Buffer.from(data || []);
  if (buf.length < 14 || buf[13] !== VERSION) return null;
  return {
    tag: buf.toString('hex', 0, 8),
    devHash: buf.toString('hex', 8, 12),
    flags: buf[12],
    playing: (buf[12] & PLAYING) !== 0,
    wake: (buf[12] & WAKE) !== 0,
    gattReady: (buf[12] & GATT_READY) !== 0,
  };
}

/** Cuts a message into numbered packets. */
function toPackets(text) {
  const data = Buffer.from(text, 'utf8'), packets = [];
  for (let number = 0; number * CHUNK < data.length; number++) {
    const header = Buffer.from([0x50, 0x52, 0, 0, 0, 0]);
    header.writeUInt16LE(number, 2);
    header.writeUInt16LE(data.length & 0xffff, 4);
    packets.push(Buffer.concat([header, data.subarray(number * CHUNK, (number + 1) * CHUNK)]));
  }
  return packets;
}

/** Puts the packets of an answer back together; gives the text once it is complete. */
class PacketReader {
  constructor() { this.parts = []; }

  add(packet) {
    const buf = Buffer.isBuffer(packet) ? packet : Buffer.from(packet || []);
    if (buf.length < 6 || buf[0] !== 0x50 || buf[1] !== 0x52) return null;
    if (buf.readUInt16LE(2) !== this.parts.length) {
      this.parts = [];
      if (buf.readUInt16LE(2) !== 0) return null;
    }
    this.parts.push(buf.subarray(6));
    const data = Buffer.concat(this.parts);
    if (data.length >= buf.readUInt16LE(4)) {
      this.parts = [];
      return data.toString('utf8');
    }
    return null;
  }
}

/**
 * Bluetooth for Override, through the system's BlueZ service:
 * - B1C1: exports a GATT server (write + notify) + persistent peripheral advert so Android phones can discover & talk to Linux over BLE.
 * - Client: scans for nearby Prism devices (exposing tag + devHash), wakes sleeping phones, and sends encrypted envelopes.
 * Safely degrades to a no-op when no Bluetooth adapter or BlueZ is present.
 */
class Bluetooth {
  constructor(dbus) {
    this.dbus = dbus;
    this.addresses = new Map();
    this.serverActive = false;
    this.persistentAdv = null;
    this.gattExports = [];
    this.adapter = '';
  }

  async open() {
    if (this.bus) return;
    const bus = this.dbus.systemBus();
    bus.on('error', () => { this.bus = null; });
    this.manager = (await within(bus.getProxyObject('org.bluez', '/'), 3000)).getInterface('org.freedesktop.DBus.ObjectManager');
    this.bus = bus;
  }

  async objects() {
    await this.open();
    return within(this.manager.GetManagedObjects(), 3000);
  }

  async adapterPath() {
    const objects = await this.objects();
    return Object.keys(objects).find((p) => objects[p][ADAPTER] && objects[p][ADAPTER].Powered.value) || '';
  }

  async api(p, name) {
    return (await within(this.bus.getProxyObject('org.bluez', p), 3000)).getInterface(name);
  }

  start(onFound) {
    if (this.listening) return;
    this.listening = true;
    (async () => {
      while (this.listening) {
        if (!await this.listenOnce(onFound).catch(() => false)) return;
        await sleep(LISTEN_EVERY);
      }
    })();
  }

  async startServer({ tag, deviceId, playing = false, onIncoming }) {
    if (this.serverActive || !this.dbus) return false;
    this.serverOpts = { tag, deviceId, playing, onIncoming };
    try {
      const adapterPath = await this.adapterPath();
      if (!adapterPath) return false;
      this.adapter = adapterPath;
      await this.registerGatt(adapterPath, onIncoming);
      await this.startPersistentAdvert(adapterPath, tag, deviceId, playing);
      this.serverActive = true;
      return true;
    } catch {
      await this.stopServer().catch(() => {});
      return false;
    }
  }

  async registerGatt(adapterPath, onIncoming) {
    const { Variant, interface: { Interface } } = this.dbus;
    const reader = new PacketReader();
    let notifying = false;
    let notifyChar = null;

    class ObjectManagerIface extends Interface {
      constructor() { super('org.freedesktop.DBus.ObjectManager'); }
      GetManagedObjects() {
        return {
          [GATT_SVC_PATH]: {
            'org.bluez.GattService1': {
              UUID: new Variant('s', SERVICE),
              Primary: new Variant('b', true),
              Characteristics: new Variant('ao', [GATT_WRITE_PATH, GATT_NOTIFY_PATH]),
            },
          },
          [GATT_WRITE_PATH]: {
            [CHARACTERISTIC]: {
              UUID: new Variant('s', WRITE_TO),
              Service: new Variant('o', GATT_SVC_PATH),
              Flags: new Variant('as', ['write', 'write-without-response']),
            },
          },
          [GATT_NOTIFY_PATH]: {
            [CHARACTERISTIC]: {
              UUID: new Variant('s', NOTIFY_FROM),
              Service: new Variant('o', GATT_SVC_PATH),
              Flags: new Variant('as', ['notify']),
            },
          },
        };
      }
    }
    ObjectManagerIface.configureMembers({ methods: { GetManagedObjects: { inSignature: '', outSignature: 'a{oa{sa{sv}}}' } } });

    class ServiceIface extends Interface {
      constructor() { super('org.bluez.GattService1'); }
      get UUID() { return SERVICE; }
      get Primary() { return true; }
    }
    ServiceIface.configureMembers({ properties: { UUID: { signature: 's', access: 'read' }, Primary: { signature: 'b', access: 'read' } } });

    class WriteCharIface extends Interface {
      constructor() { super(CHARACTERISTIC); }
      get UUID() { return WRITE_TO; }
      get Service() { return GATT_SVC_PATH; }
      get Flags() { return ['write', 'write-without-response']; }
      async WriteValue(value) {
        const whole = reader.add(Buffer.from(value || []));
        if (whole === null || typeof onIncoming !== 'function') return;
        const reply = await Promise.resolve(onIncoming(whole)).catch(() => '');
        if (reply && notifying && notifyChar) {
          for (const pkt of toPackets(reply)) {
            notifyChar.sendPacket(pkt);
            await sleep(18);
          }
        }
      }
    }
    WriteCharIface.configureMembers({
      properties: {
        UUID: { signature: 's', access: 'read' },
        Service: { signature: 'o', access: 'read' },
        Flags: { signature: 'as', access: 'read' },
      },
      methods: { WriteValue: { inSignature: 'aya{sv}', outSignature: '' } },
    });

    class NotifyCharIface extends Interface {
      constructor() { super(CHARACTERISTIC); this._val = Buffer.alloc(0); }
      get UUID() { return NOTIFY_FROM; }
      get Service() { return GATT_SVC_PATH; }
      get Flags() { return ['notify']; }
      get Value() { return [...this._val]; }
      StartNotify() { notifying = true; }
      StopNotify() { notifying = false; }
      sendPacket(buf) {
        this._val = buf;
        Interface.emitPropertiesChanged(this, { Value: [...buf] }, []);
      }
    }
    NotifyCharIface.configureMembers({
      properties: {
        UUID: { signature: 's', access: 'read' },
        Service: { signature: 'o', access: 'read' },
        Flags: { signature: 'as', access: 'read' },
        Value: { signature: 'ay', access: 'read' },
      },
      methods: { StartNotify: { inSignature: '', outSignature: '' }, StopNotify: { inSignature: '', outSignature: '' } },
    });

    const om = new ObjectManagerIface();
    const svc = new ServiceIface();
    const wc = new WriteCharIface();
    notifyChar = new NotifyCharIface();
    this.gattExports = [
      [GATT_APP_PATH, om],
      [GATT_SVC_PATH, svc],
      [GATT_WRITE_PATH, wc],
      [GATT_NOTIFY_PATH, notifyChar],
    ];
    for (const [p, iface] of this.gattExports) this.bus.export(p, iface);
    const mgr = await this.api(adapterPath, GATT_MANAGER);
    await within(mgr.RegisterApplication(GATT_APP_PATH, {}), 5000);
  }

  async startPersistentAdvert(adapterPath, tag, deviceId, playing) {
    const { Variant } = this.dbus;
    const payload = encodePayload(tag, deviceId, { playing, gattReady: true });
    const values = {
      Type: new Variant('s', 'peripheral'),
      ServiceUUIDs: new Variant('as', [SERVICE]),
      ManufacturerData: new Variant('a{qv}', { [COMPANY]: new Variant('ay', payload) }),
    };
    const adv = new (advertisementClass(this.dbus))(values);
    this.persistentAdv = adv;
    this.bus.export(ADV_PATH, adv);
    const advertiser = await this.api(adapterPath, ADVERTISER);
    await within(advertiser.RegisterAdvertisement(ADV_PATH, {}), 3000);
  }

  async stopServer(disconnectBus = false) {
    this.serverActive = false;
    const adapterPath = this.adapter || '';
    const bus = this.bus;
    try {
      if (bus && this.persistentAdv) {
        try {
          if (adapterPath) {
            const advertiser = await this.api(adapterPath, ADVERTISER);
            await within(advertiser.UnregisterAdvertisement(ADV_PATH), 2000).catch(() => {});
          }
        } catch {}
        try { bus.unexport(ADV_PATH, this.persistentAdv); } catch {}
        this.persistentAdv = null;
      }
      if (bus && this.gattExports.length) {
        try {
          if (adapterPath) {
            const mgr = await this.api(adapterPath, GATT_MANAGER);
            await within(mgr.UnregisterApplication(GATT_APP_PATH), 2000).catch(() => {});
          }
        } catch {}
        for (const [p, iface] of this.gattExports) {
          try { bus.unexport(p, iface); } catch {}
        }
        this.gattExports = [];
      }
    } finally {
      if (disconnectBus && bus && this.bus === bus) {
        try { bus.disconnect(); } catch {}
        this.bus = null;
      }
    }
  }

  stop() {
    this.listening = false;
    this.stopServer(true).catch(() => {});
  }

  /** Listens for a few seconds; false when this computer has no Bluetooth to listen with. */
  async listenOnce(onFound) {
    const p = await this.adapterPath();
    if (!p) return false;
    const adapter = await this.api(p, ADAPTER);
    const { Variant } = this.dbus;
    await adapter.SetDiscoveryFilter({ Transport: new Variant('s', 'le'), DuplicateData: new Variant('b', true) });
    await adapter.StartDiscovery();
    await sleep(LISTEN_FOR);
    const objects = await this.objects();
    await adapter.StopDiscovery().catch(() => {});
    for (const [device, interfaces] of Object.entries(objects)) {
      const heard = interfaces[DEVICE] && interfaces[DEVICE].ManufacturerData;
      const data = heard && heard.value[COMPANY] && Buffer.from(heard.value[COMPANY].value);
      // without a signal strength BlueZ only remembers the device from before
      const decoded = data && interfaces[DEVICE].RSSI ? decodeAdvert(data) : null;
      if (!decoded) continue;
      this.addresses.set(decoded.tag, device);
      onFound(decoded.tag, decoded.devHash, device);
    }
    return true;
  }

  /** Calls out for a moment so a sleeping phone opens its ears, then restores persistent advertising if running. */
  async wake(tag, deviceId) {
    if (this.waking) return;
    this.waking = true;
    try {
      const p = await this.adapterPath();
      if (!p) return;
      const { Variant } = this.dbus;
      const advertiser = await this.api(p, ADVERTISER);
      const hadPersistent = !!this.persistentAdv;
      if (hadPersistent) {
        await advertiser.UnregisterAdvertisement(ADV_PATH).catch(() => {});
        try { this.bus.unexport(ADV_PATH, this.persistentAdv); } catch {}
        this.persistentAdv = null;
      }
      const values = { Type: new Variant('s', 'broadcast'), ManufacturerData: new Variant('a{qv}', { [COMPANY]: new Variant('ay', wakePayload(tag, deviceId)) }) };
      const adv = new (advertisementClass(this.dbus))(values);
      this.bus.export(ADV_PATH, adv);
      try {
        await within(advertiser.RegisterAdvertisement(ADV_PATH, {}), 3000);
        await sleep(2600);
        await advertiser.UnregisterAdvertisement(ADV_PATH).catch(() => {});
      } finally {
        try { this.bus.unexport(ADV_PATH, adv); } catch {}
        if (hadPersistent && this.serverActive && this.serverOpts) {
          await this.startPersistentAdvert(p, this.serverOpts.tag, this.serverOpts.deviceId, this.serverOpts.playing).catch(() => {});
        }
      }
    } finally {
      this.waking = false;
    }
  }

  /** Sends one sealed message to a device in radio range; '' when it cannot be reached. */
  async send({ tag, address, deviceId }, text, otherTag) {
    if (!this.listening) return '';
    try {
      this.wake(tag, deviceId).catch(() => {});
      const p = address || this.addresses.get(tag) || this.addresses.get(otherTag);
      return p ? await within(this.talk(p, text), 20000) : '';
    } catch { return ''; }
  }

  async talk(p, text) {
    const device = await this.api(p, DEVICE);
    await within(device.Connect(), 8000);
    try {
      const { writeTo, notifyFrom } = await this.findCharacteristics(p);
      const reader = new PacketReader();
      const properties = (await this.bus.getProxyObject('org.bluez', notifyFrom)).getInterface('org.freedesktop.DBus.Properties');
      const answer = new Promise((resolve) => {
        properties.on('PropertiesChanged', (name, changed) => {
          const whole = name === CHARACTERISTIC && changed.Value ? reader.add(Buffer.from(changed.Value.value)) : null;
          if (whole !== null) resolve(whole);
        });
      });
      await (await this.api(notifyFrom, CHARACTERISTIC)).StartNotify();
      const writer = await this.api(writeTo, CHARACTERISTIC);
      for (const packet of toPackets(text)) await within(writer.WriteValue(packet, {}), 3000);
      return await within(answer, 6000);
    } finally { device.Disconnect().catch(() => {}); }
  }

  async findCharacteristics(devicePath) {
    for (let tries = 0; tries < 20; tries++) {
      const objects = Object.entries(await this.objects()).filter(([p]) => p.startsWith(devicePath + '/'));
      const find = (uuid) => (objects.find(([, item]) => item[CHARACTERISTIC] && item[CHARACTERISTIC].UUID.value === uuid) || [])[0];
      if (objects.some(([, item]) => item['org.bluez.GattService1'] && item['org.bluez.GattService1'].UUID.value === SERVICE) && find(WRITE_TO) && find(NOTIFY_FROM)) {
        return { writeTo: find(WRITE_TO), notifyFrom: find(NOTIFY_FROM) };
      }
      await sleep(250);
    }
    throw new Error('Not a Prism device');
  }
}

let Advertisement;
function advertisementClass({ interface: { Interface } }) {
  if (Advertisement) return Advertisement;
  Advertisement = class extends Interface {
    constructor(values) { super('org.bluez.LEAdvertisement1'); this.values = values; }
    get Type() { return this.values.Type.value; }
    get ServiceUUIDs() { return this.values.ServiceUUIDs ? this.values.ServiceUUIDs.value : []; }
    get ManufacturerData() { return this.values.ManufacturerData.value; }
    Release() {}
  };
  Advertisement.configureMembers({
    properties: {
      Type: { signature: 's', access: 'read' },
      ServiceUUIDs: { signature: 'as', access: 'read' },
      ManufacturerData: { signature: 'a{qv}', access: 'read' },
    },
    methods: { Release: { inSignature: '', outSignature: '' } },
  });
  return Advertisement;
}

module.exports = { Bluetooth, encodePayload, decodeAdvert, wakePayload, toPackets, PacketReader, COMPANY, VERSION, SERVICE, WRITE_TO, NOTIFY_FROM };
