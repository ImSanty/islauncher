// Algoritmo literal de VoxeliteLauncher/src/assets/js/utils/database.js (T2 verificación .vdb de cuentas)
const fs = require('fs');
const crypto = require('crypto');

const ALGORITHM = 'aes-256-cbc';
const SECRET_KEY = crypto.createHash('sha256').update('VoxeliteLauncher').digest();
const IV_LENGTH = 16;

function encrypt(text) {
  const iv = crypto.randomBytes(IV_LENGTH);
  const cipher = crypto.createCipheriv(ALGORITHM, SECRET_KEY, iv);
  let encrypted = cipher.update(text);
  encrypted = Buffer.concat([encrypted, cipher.final()]);
  return iv.toString('hex') + ':' + encrypted.toString('hex');
}

function decrypt(text) {
  try {
    const parts = text.split(':');
    const iv = Buffer.from(parts.shift(), 'hex');
    const encryptedText = Buffer.from(parts.join(':'), 'hex');
    const decipher = crypto.createDecipheriv(ALGORITHM, SECRET_KEY, iv);
    let decrypted = decipher.update(encryptedText);
    decrypted = Buffer.concat([decrypted, decipher.final()]);
    return decrypted.toString();
  } catch (e) {
    return null;
  }
}

// 1) la cuenta escrita por Java se parsea con el code path del launcher original
const rows = JSON.parse(decrypt(fs.readFileSync(process.argv[2], 'utf8')));
const acc = JSON.parse(rows[0].json_data);
console.log('node lee cuenta de Java:',
  'access_token=' + acc.access_token,
  'client_token=' + acc.client_token,
  'uuid=' + acc.uuid,
  'name=' + acc.name,
  'meta.type=' + acc.meta.type,
  'meta.demo=' + acc.meta.demo,
  'xuid=' + acc.xboxAccount.xuid + '(' + typeof acc.xboxAccount.xuid + ')',
  'gamertag=' + acc.xboxAccount.gamertag,
  'skins=' + acc.profile.skins.length,
  'base64=' + acc.profile.skins[0].base64.slice(0, 22),
  'refresh_token=' + acc.refresh_token);

// 2) cuenta con la forma de types.d.ts escrita por "Electron" → Java debe leerla
const electronAccount = {
  access_token: 'mc_token_x',
  client_token: 'ct-x',
  uuid: '0f1e2d3c4b5a6978',
  name: 'Alex',
  user_properties: '{}',
  refresh_token: 'rt-x',
  meta: { type: 'Xbox', access_token_expires_in: Date.now() + 86400000, demo: false },
  xboxAccount: { xuid: 12345678901234, gamertag: 'AlexG', ageGroup: '1' },
  profile: { skins: [{ id: 'classic', url: 'https://textures.example/skin.png', sha1: 'aabb', size: 0 }], capes: [] }
};
fs.writeFileSync(process.argv[3], encrypt(JSON.stringify([{ id: 2, json_data: JSON.stringify(electronAccount) }])));
console.log('node escribió auth_node.vdb (fila id=2)');
