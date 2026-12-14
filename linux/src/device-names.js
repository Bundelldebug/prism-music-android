'use strict';
const fs = require('node:fs');
const os = require('node:os');

let rules = [];
try { rules = require('./generated/device-names.json'); } catch {}

const isKorean = () => /^ko\b|^ko_/i.test(process.env.LC_ALL || process.env.LC_MESSAGES || process.env.LANG || '');

const BRANDS = /^(SAMSUNG|XIAOMI|REDMI|POCO|LENOVO|MOTOROLA|MOTO|HONOR|OPPO|ONEPLUS|VIVO|IQOO|LG|HP|ASUS|MSI|ACER)\s+/;
const LG_GRAM = /\b(14|15|16|17)(Z9[0-9][A-Z0-9-]*|T9[0-9][A-Z0-9-]*|U7[0-9][A-Z0-9-]*)\b/i;
const ASUS_ROG = /\b(GA40[0-9][A-Z0-9-]*|GU60[0-9][A-Z0-9-]*|G614[A-Z0-9-]*|G634[A-Z0-9-]*|G814[A-Z0-9-]*|GV[0-9]{3}[A-Z0-9-]*|GZ[0-9]{3}[A-Z0-9-]*)\b/i;
const ASUS = /\b(UX[0-9]{4}[A-Z0-9-]*|UM[0-9]{4}[A-Z0-9-]*|S5[0-9]{3}[A-Z0-9-]*|M1[0-9]{3}[A-Z0-9-]*|X1[0-9]{3}[A-Z0-9-]*|FA[0-9]{3}[A-Z0-9-]*|FX[0-9]{3}[A-Z0-9-]*)\b/i;
const ACER = /\b(SFG[0-9-]+|SFX[0-9-]+|SFE[0-9-]+|PHN[0-9-]+|PH[0-9]{2,3}[A-Z0-9-]*|ANV?[0-9]{2,3}[A-Z0-9-]*)\b/i;

/** The name people know a device by: "SM-S948N" becomes "Galaxy S26 Ultra". Unknown names stay as they are. */
function friendlyName(rawName) {
  const name = String(rawName || '').replace(/[\r\n\t]+/g, ' ').trim().replace(/\s+-\s+(PVAL|EVT|DVT|PVT|MP).*$/i, '').trim();
  if (!name) return '';
  const korean = isKorean(), upper = name.toUpperCase(), stripped = upper.replace(BRANDS, '');
  for (const [prefix, en, ko] of rules) {
    if (stripped.startsWith(prefix) || upper.includes(prefix)) return korean ? ko : en;
  }
  const laptop = laptopName(upper, korean);
  if (laptop) return laptop;
  return korean && upper.includes('GALAXY BOOK') ? koreanGalaxyBook(name) : name;
}

function laptopName(upper, korean) {
  const gram = LG_GRAM.exec(upper);
  if (gram) {
    const [, size, series] = gram;
    if (series.startsWith('U')) return (korean ? 'LG 울트라PC ' : 'LG UltraPC ') + size;
    if (series.startsWith('T')) return (korean ? 'LG 그램 360 ' : 'LG gram 360 ') + size;
    return (korean ? 'LG 그램 ' : 'LG gram ') + size;
  }
  const rog = ASUS_ROG.exec(upper);
  if (rog) return /^G[AU]/.test(rog[1]) ? 'ASUS ROG Zephyrus' : /^G[VZ]/.test(rog[1]) ? 'ASUS ROG Flow' : 'ASUS ROG Strix';
  const asus = ASUS.exec(upper);
  if (asus) return /^U[XM]/.test(asus[1]) ? 'ASUS Zenbook' : /^F[AX]/.test(asus[1]) ? 'ASUS TUF Gaming' : 'ASUS Vivobook';
  const acer = ACER.exec(upper);
  if (acer) return acer[1].startsWith('SF') ? 'Acer Swift' : acer[1].startsWith('PH') ? 'Acer Predator Helios' : 'Acer Nitro';
  return '';
}

function koreanGalaxyBook(name) {
  return name.replace(/^Samsung\s+/i, '').replace(/\bGalaxy Book/i, '갤럭시 북').replace(/\bUltra\b/i, '울트라').replace(/\bPro\b/i, '프로').trim();
}

function isPlaceholder(text) {
  const lower = String(text || '').trim().toLowerCase();
  return !lower || lower === 'none' || lower === 'system product name' || /to be filled|default string|not applicable|virtual machine/.test(lower);
}

/** This computer's model from its firmware, else its network name. */
let ownName = '';
function computerName() {
  if (!ownName) ownName = firmwareName() || os.hostname() || 'Linux';
  return ownName;
}

function firmwareName() {
  const field = (name) => { try { return fs.readFileSync('/sys/class/dmi/id/' + name, 'utf8').trim(); } catch { return ''; } };
  const maker = field('sys_vendor').toLowerCase();
  // Lenovo puts the name people know ("ThinkPad X1 Carbon Gen 12") in the version field
  const order = maker.includes('lenovo') ? ['product_version', 'product_name', 'product_family'] : ['product_name', 'product_family', 'board_name'];
  const model = order.map(field).find((text) => !isPlaceholder(text) && text !== 'Lenovo Product');
  const name = model ? friendlyName(model) : '';
  return name ? withBrand(maker, name) : '';
}

function withBrand(maker, name) {
  const brands = [[/lg electronics/, 'LG'], [/hp|hewlett/, 'HP'], [/lenovo/, 'Lenovo'], [/asus/, 'ASUS'], [/micro-star|msi/, 'MSI'], [/acer/, 'Acer']];
  for (const [pattern, brand] of brands) {
    if (pattern.test(maker) && !name.toLowerCase().includes(brand.toLowerCase())) return brand + ' ' + name;
  }
  return name;
}

module.exports = { friendlyName, computerName };
