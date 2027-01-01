const subtle = window.crypto.subtle;
const enc = new TextEncoder(), dec = new TextDecoder();
export const b64 = (buf) => { let s = ''; for (const b of new Uint8Array(buf)) s += String.fromCharCode(b); return btoa(s); };
export const unb64 = (s) => Uint8Array.from(atob(s), (c) => c.charCodeAt(0));
export const sha256Hex = async (text) =>
  [...new Uint8Array(await subtle.digest('SHA-256', enc.encode(text)))].map((b) => b.toString(16).padStart(2, '0')).join('');
export const toPem = async (key) =>
  `-----BEGIN PUBLIC KEY-----\n${b64(await subtle.exportKey('spki', key)).match(/.{1,64}/g).join('\n')}\n-----END PUBLIC KEY-----`;
const fromPem = (pem, alg, usage) =>
  subtle.importKey('spki', unb64(pem.replace(/-----[^-]+-----|\s/g, '')), alg, true, [usage]);

const rsa = (name) => ({ name, modulusLength: 2048, publicExponent: new Uint8Array([1, 0, 1]), hash: 'SHA-256' });
export const generateSigningKeys = () => subtle.generateKey(rsa('RSA-PSS'), false, ['sign', 'verify']);
export const generateServerKeys = () => subtle.generateKey(rsa('RSA-OAEP'), false, ['encrypt', 'decrypt']); // mock only

// ADJUST the field names here to match your Java EncryptedPaymentEnvelope record.
export async function buildEnvelope(payload, signingKey, serverPem) {
  const bytes = enc.encode(JSON.stringify(payload));
  const aes = await subtle.generateKey({ name: 'AES-GCM', length: 256 }, true, ['encrypt']);
  const iv = crypto.getRandomValues(new Uint8Array(12));
  const ciphertext = await subtle.encrypt({ name: 'AES-GCM', iv }, aes, bytes); // 16-byte tag appended
  const serverKey = await fromPem(serverPem, { name: 'RSA-OAEP', hash: 'SHA-256' }, 'encrypt');
  const encryptedKey = await subtle.encrypt({ name: 'RSA-OAEP' }, serverKey, await subtle.exportKey('raw', aes));
  const signature = await subtle.sign({ name: 'RSA-PSS', saltLength: 32 }, signingKey, bytes);
  return {
    senderDeviceId: payload.senderDeviceId, idempotencyKey: payload.idempotencyKey,
    encryptedKey: b64(encryptedKey), iv: b64(iv), ciphertext: b64(ciphertext), signature: b64(signature),
  };
}

// Mock server side: unwrap, decrypt, verify signature.
export async function openEnvelope(env, serverPrivateKey, devicePem) {
  const raw = await subtle.decrypt({ name: 'RSA-OAEP' }, serverPrivateKey, unb64(env.encryptedKey));
  const aes = await subtle.importKey('raw', raw, 'AES-GCM', false, ['decrypt']);
  const bytes = await subtle.decrypt({ name: 'AES-GCM', iv: unb64(env.iv) }, aes, unb64(env.ciphertext));
  const pub = await fromPem(devicePem, { name: 'RSA-PSS', hash: 'SHA-256' }, 'verify');
  const ok = await subtle.verify({ name: 'RSA-PSS', saltLength: 32 }, pub, unb64(env.signature), bytes);
  if (!ok) throw new Error('Bad signature');
  return JSON.parse(dec.decode(bytes));
}
