// Algoritmo copiado literal de VoxeliteLauncher/src/assets/js/utils/database.js (T1.3 verificación bidireccional)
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
    const textParts = text.split(':');
    const iv = Buffer.from(textParts.shift(), 'hex');
    const encryptedText = Buffer.from(textParts.join(':'), 'hex');
    const decipher = crypto.createDecipheriv(ALGORITHM, SECRET_KEY, iv);
    let decrypted = decipher.update(encryptedText);
    decrypted = Buffer.concat([decrypted, decipher.final()]);
    return decrypted.toString();
  } catch (error) {
    return null;
  }
}

// 1) el .vdb escrito por Java se lee con el algoritmo del launcher original
const fromJava = fs.readFileSync(process.argv[2], 'utf8');
const plain = decrypt(fromJava);
console.log('node lee .vdb de Java →', plain);
const rows = JSON.parse(plain);
console.log('parse ok, filas:', rows.length, 'id:', rows[0].id, 'json_data:', rows[0].json_data);

// 2) el launcher original escribe un .vdb que Java debe poder leer
fs.writeFileSync(process.argv[3], encrypt('[{"id":7,"json_data":"{\\"n\\":99}"}]'));
console.log('node encrypt ok →', process.argv[3]);
