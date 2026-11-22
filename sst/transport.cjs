// The Auth client, authenticated handshake, record framing and session crypto come from SST.
const sst = require('../.local/iotauth/entity/node/accessors/node_modules/iotAuth');
const common = require('../.local/iotauth/entity/node/accessors/node_modules/common');
const crypto = require('node:crypto');
const fs = require('node:fs');
const {signingKey} = require('./identity.cjs');
let cfg, key, verifier, brokerRelease;
const clients = new Map();
const peers = new Map();
function init(directory, host, release) {
    const conf = JSON.parse(fs.readFileSync(directory + '/identity.json', 'utf8'));
    cfg = {authInfo:{id:101, host, port:24970}, entityInfo:{
        name:conf.entity, distProtocol:'TCP', usePermanentDistKey:true, connectionTimeout:6000,
        permanentDistKey: {cipherKeyVal:fs.readFileSync(directory+'/cipher.key'),
            macKeyVal:fs.readFileSync(directory+'/mac.key'), absValidity:new Date(Date.now()+86400000)}
    }, cryptoInfo:{distributionCryptoSpec:{cipher:'aes-128-cbc',mac:'sha256'}, sessionCryptoSpec:{cipher:'aes-128-cbc',mac:'sha256'}}};
    key = signingKey(cfg.entityInfo.permanentDistKey.macKeyVal);
    verifier = conf.verifiers || {};
    brokerRelease = release;
}
function fresh(purpose) {
    const options = sst.getSessionKeyReqOptions(cfg,cfg.entityInfo.permanentDistKey,purpose,1);
    return new Promise((ok,fail) => sst.sendSessionKeyReq(options, keys => {
        if (keys.length === 1) ok(keys[0]); else fail(Error('unexpected key count'));
    }, {onError: e => fail(Error(String(e)))}, null));
}
function privilege(action, seconds) {
    const duration = Math.max(1, Math.min(600, Math.floor(seconds)))+'*sec';
    const options = sst.getPrivilegeReqOptions(cfg,action,'Helper','Schedule',duration,duration,duration);
    return new Promise((ok,fail) => sst.privilegeRequest(options, response => {
        const policy = response.communicationPolicy;
        if (policy && (policy.action===action || (action==='DelegationGrant' && policy.newPolicy != null))) ok(action);
        else fail(Error('Auth did not acknowledge '+action+' '+JSON.stringify(Object.keys(policy||{}))));
    },{onError:e=>fail(Error(String(e))),onPrivilege:()=>{}}));
}
async function connect() {
    const sk = await fresh({group:'Schedule'});
    return new Promise((ok,fail) => {
        const record = {id:String(sk.id)};
        sst.initializeSecureCommunication({serverHost:'127.0.0.1',serverPort:24980,sessionKey:sk,
            sessionCryptoSpec:cfg.cryptoInfo.sessionCryptoSpec,sessionProtocol:'TCP',handshakeTimeout:6000},{
            onConnection:socket=>{ record.socket=socket; clients.set(record.id,record); ok(record.id); },
            onError:e=>{ fail(Error(String(e))); record.reject?.(Error(String(e))); },
            onClose:()=>{clients.delete(record.id); record.reject?.(Error('peer closed'));},
            onData:data=>{const receive=record.resolve; record.resolve=record.reject=null; receive?.(data.toString('utf8'));}
        });
    });
}
function proofMessage(entity,id,task,ticket,order) {
    return Buffer.from(JSON.stringify(['calendar/claim/v1',entity,id,task,ticket,order]));
}
function exchange(id,task,ticket,order) {
    const record=clients.get(id);
    if (!record || record.resolve) throw Error('session unavailable');
    const entity=cfg.entityInfo.name;
    const sig=crypto.sign(null,proofMessage(entity,id,task,ticket,order),key).toString('base64');
    return new Promise((ok,fail)=>{
        record.resolve=ok; record.reject=fail;
        if (!record.socket.send(Buffer.from(JSON.stringify({entity,task,ticket,order,sig})))) fail(Error('session expired'));
    });
}
function listen() {
    return new Promise((ok,fail)=>sst.initializeSecureServer({serverPort:24980,
        sessionCryptoSpec:cfg.cryptoInfo.sessionCryptoSpec,sessionProtocol:'TCP',handshakeTimeout:6000},{
        onServerListening:()=>ok('listening'), onServerError:e=>fail(Error(String(e))),
        onClientRequest:async (raw,socket,finish)=>{
            try {
                const id=common.readVariableUIntBE(raw,0,common.SESSION_KEY_ID_SIZE);
                const sk=await fresh({keyId:id});
                if (sk.id!==id) throw Error('key id mismatch');
                finish(raw,socket,sk);
            } catch { socket.destroy(); }
        },
        onConnection:(instance,socket)=>peers.set(instance.id,socket),
        onClose:id=>peers.delete(id), onError:(_e,id)=>peers.get(id)?.close(),
        onData:(data,index)=>{
            const socket=peers.get(index);
            if (!socket || !data) return;
            let response='{"denied":"identity"}';
            try {
                const {entity,task,ticket,order,sig}=JSON.parse(data.toString('utf8'));
                const id=String(socket.sessionKey.id);
                if (Object.hasOwn(verifier,entity) && crypto.verify(null,proofMessage(entity,id,task,ticket,order),
                    verifier[entity],Buffer.from(sig,'base64'))) {
                    response=brokerRelease(entity,id,task,ticket,order);
                }
            } catch { response='{"denied":"invalid_request"}'; }
            socket.send(Buffer.from(response));
        }
    }));
}
function close(id) { clients.get(id)?.socket.close(); return 'closed'; }
module.exports={init,privilege,listen,connect,exchange,close};
