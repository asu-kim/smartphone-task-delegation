// Associate a public verifier with each SST entity without giving the broker its distribution key.
const crypto = require('node:crypto');
function signingKey(macKey) {
    const seed = crypto.hkdfSync('sha256', macKey, Buffer.alloc(0), 'calendar/peer-binding/v1', 32);
    return crypto.createPrivateKey({ key: Buffer.concat([Buffer.from('302e020100300506032b657004220420','hex'), Buffer.from(seed)]), format:'der', type:'pkcs8' });
}
exports.signingKey = signingKey;
exports.publicKey = macKey => crypto.createPublicKey(signingKey(macKey)).export({format:'pem',type:'spki'});
