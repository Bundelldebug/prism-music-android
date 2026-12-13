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
const WAKE = 2;
const CHUNK = 180;
const LISTEN_FOR = 5000;
const LISTEN_EVERY = 60000;

const ADAPTER = 'org.bluez.Adapter1';
const DEVICE = 'org.bluez.Device1';
const CHARACTERISTIC = 'org.bluez.GattCharacteristic1';
const ADVERTISER = 'org.bluez.LEAdvertisingManager1';

const within = (promise, ms) => Promise.race([promise, sleep(ms).then(() => { throw new Error('Bluetooth timed out'); })]);

/** "Prism is here" as broadcast over the air: key tag, device hash, flags, version. */
function wakePayload(tag, deviceId) {
  const hash = crypto.createHash('sha256').update(deviceId).digest();
  return Buffer.concat([Buffer.from(tag, 'hex'), hash.subarray(0, 4), Buffer.from([WAKE | PC_FORM, VERSION])]);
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
    if (packet.length < 6 || packet[0] !== 0x50 || packet[1] !== 0x52) return null;
    if (packet.readUInt16LE(2) !== this.parts.length) { this.parts = []; if (packet.readUInt16LE(2) !== 0) return null; }
    this.parts.push(packet.subarray(6));
    const data = Buffer.concat(this.parts);
    return data.length >= packet.readUInt16LE(4) ? data.toString('utf8') : null;
  }
}

/**
 * Bluetooth for Override, through the system's BlueZ service: finds Prism devices that share no network with this one, wakes
 * them and carries one message and its answer. Without an adapter or BlueZ it does nothing.
 */
class Bluetooth {
  constructor(dbus) {
    this.dbus = dbus;
    this.addresses = new Map();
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
    return Object.keys(objects).find((path) => objects[path][ADAPTER] && objects[path][ADAPTER].Powered.value) || '';
  }

  async api(path, name) {
    return (await within(this.bus.getProxyObject('org.bluez', path), 3000)).getInterface(name);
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

  stop() {
    this.listening = false;
    if (this.bus) { try { this.bus.disconnect(); } catch {} }
    this.bus = null;
  }

  /** Listens for a few seconds; false when this computer has no Bluetooth to listen with. */
  async listenOnce(onFound) {
    const path = await this.adapterPath();
    if (!path) return false;
    const adapter = await this.api(path, ADAPTER);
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
      if (!data || data.length < 14 || data[13] !== VERSION || !interfaces[DEVICE].RSSI) continue;
      const tag = data.toString('hex', 0, 8);
      this.addresses.set(tag, device);
      onFound(tag, device);
    }
    return true;
  }

  /** Calls out for a moment, so that a sleeping phone opens its ears. */
  async wake(tag, deviceId) {
    const path = await this.adapterPath();
    if (!path) return;
    const { Variant } = this.dbus, target = '/com/prism/advertisement';
    const values = { Type: new Variant('s', 'broadcast'), ManufacturerData: new Variant('a{qv}', { [COMPANY]: new Variant('ay', wakePayload(tag, deviceId)) }) };
    const advertisement = new (advertisementClass(this.dbus))(values);
    this.bus.export(target, advertisement);
    const advertiser = await this.api(path, ADVERTISER);
    try {
      await within(advertiser.RegisterAdvertisement(target, {}), 3000);
      await sleep(2600);
      await advertiser.UnregisterAdvertisement(target);
    } finally { this.bus.unexport(target, advertisement); }
  }

  /** Sends one sealed message to a device in radio range; '' when it cannot be reached. */
  async send({ tag, address, deviceId }, text, otherTag) {
    if (!this.listening) return '';
    try {
      this.wake(tag, deviceId).catch(() => {});
      const path = address || this.addresses.get(tag) || this.addresses.get(otherTag);
      return path ? await within(this.talk(path, text), 20000) : '';
    } catch { return ''; }
  }

  async talk(path, text) {
    const device = await this.api(path, DEVICE);
    await within(device.Connect(), 8000);
    try {
      const { writeTo, notifyFrom } = await this.findCharacteristics(path);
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
      const objects = Object.entries(await this.objects()).filter(([path]) => path.startsWith(devicePath + '/'));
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
    get ManufacturerData() { return this.values.ManufacturerData.value; }
    Release() {}
  };
  Advertisement.configureMembers({
    properties: { Type: { signature: 's', access: 'read' }, ManufacturerData: { signature: 'a{qv}', access: 'read' } },
    methods: { Release: { inSignature: '', outSignature: '' } },
  });
  return Advertisement;
}

module.exports = { Bluetooth, toPackets, PacketReader, wakePayload };
