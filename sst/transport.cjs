// The Auth client, authenticated handshake, record framing and session crypto come from SST.
const sst = require('../.local/iotauth/entity/node/accessors/node_modules/iotAuth');
const common = require('../.local/iotauth/entity/node/accessors/node_modules/common');
const crypto = require('node:crypto');
const fs = require('node:fs');
const {signingKey} = require('./identity.cjs');
let cfg, key, verifier, remoteEntities, brokerRelease;
const challenges = new Map();
const clients = new Map();
const peers = new Map();
function init(directory, host, release) {
    const conf = JSON.parse(fs.readFileSync(directory + '/identity.json', 'utf8'));
    cfg = {authInfo:{id:101, host:conf.authHost || host, port:conf.authPort || 24970}, entityInfo:{
        name:conf.entity, distProtocol:'TCP', usePermanentDistKey:true, connectionTimeout:6000,
        permanentDistKey: {cipherKeyVal:fs.readFileSync(directory+'/cipher.key'),
            macKeyVal:fs.readFileSync(directory+'/mac.key'), absValidity:new Date(Date.now()+86400000)}
    }, cryptoInfo:{distributionCryptoSpec:{cipher:'aes-128-cbc',mac:'sha256'}, sessionCryptoSpec:{cipher:'aes-128-cbc',mac:'sha256'}}};
    key = signingKey(cfg.entityInfo.permanentDistKey.macKeyVal);
    verifier = conf.verifiers || {};
    remoteEntities = new Set(conf.remoteEntities || []);
    brokerRelease = release;
}
function fresh(purpose) {
    const options = sst.getSessionKeyReqOptions(cfg,cfg.entityInfo.permanentDistKey,purpose,1);
    return new Promise((ok,fail) => sst.sendSessionKeyReq(options, keys => {
        if (keys.length === 1) ok(keys[0]); else fail(Error('unexpected key count'));
    }, {onError: e => fail(Error(String(e)))}, null));
}
function privilege(action, seconds, subject = 'Helper') {
    const duration = Math.max(1, Math.min(600, Math.floor(seconds)))+'*sec';
    const options = sst.getPrivilegeReqOptions(cfg,action,subject,'Schedule',duration,'10*min','2*min');
    return new Promise((ok,fail) => sst.privilegeRequest(options, response => {
        const policy = response.communicationPolicy;
        if (policy && policy.action===action) ok(action);
        else fail(Error('Auth did not acknowledge '+action+' '+JSON.stringify(Object.keys(policy||{}))));
    },{onError:e=>fail(Error(String(e))),onPrivilege:()=>{}}));
}
async function connect(port = 24980) {
    const start=process.hrtime.bigint();
    const sk = await fresh({group:'Schedule'});
    const keyed=process.hrtime.bigint();
    return new Promise((ok,fail) => {
        const record = {id:String(sk.id)};
        sst.initializeSecureCommunication({serverHost:'127.0.0.1',serverPort:port,sessionKey:sk,
            sessionCryptoSpec:cfg.cryptoInfo.sessionCryptoSpec,sessionProtocol:'TCP',handshakeTimeout:6000},{
            onConnection:socket=>{ record.socket=socket; record.timing={key_ms:Number(keyed-start)/1e6,handshake_ms:Number(process.hrtime.bigint()-keyed)/1e6}; clients.set(record.id,record); ok(record.id); },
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
    return send(id,{entity,task,ticket,order,sig});
}
function send(id, message) {
    const record = clients.get(id);
    if (!record || record.resolve) throw Error('session unavailable');
    return new Promise((ok,fail) => {
        record.resolve = ok;
        record.reject = fail;
        if (!record.socket.send(Buffer.from(JSON.stringify(message)))) {
            record.resolve = record.reject = null;
            fail(Error('session expired'));
        }
    });
}
function remoteProof(id, request, nonce) {
    return Buffer.from(JSON.stringify(['office/claim/v1', id, request.entity, request.task,
        request.operation, request.phase, nonce]));
}
async function remoteRequest(id, task, operation, phase = 'commit') {
    const request = {entity:cfg.entityInfo.name, task, operation, phase};
    const reply = await send(id, {type:'challenge', ...request});
    const nonce = JSON.parse(reply).challenge;
    if (!nonce) return reply;
    const sig = crypto.sign(null,remoteProof(id,request,nonce),key).toString('base64');
    return send(id, {type:'claim', sig});
}
function remoteResponse(index, id, request) {
    if (request.type === 'challenge') {
        challenges.delete(index);
        if (!remoteEntities.has(request.entity) || !Object.hasOwn(verifier,request.entity) ||
            typeof request.task !== 'string' || request.task.length > 80 ||
            !['first_available','prepare_invitation','list_grants'].includes(request.operation) ||
            !['commit','preview'].includes(request.phase)) return '{"denied":"request"}';
        const nonce = crypto.randomBytes(32).toString('base64');
        challenges.set(index,{request, nonce, expires:Date.now()+30000});
        return JSON.stringify({challenge:nonce});
    }
    const pending = challenges.get(index);
    challenges.delete(index);
    if (!pending || pending.expires <= Date.now()) return '{"denied":"challenge"}';
    const {entity,task,operation,phase} = pending.request;
    if (!crypto.verify(null,remoteProof(id,pending.request,pending.nonce),verifier[entity],
            Buffer.from(request.sig,'base64'))) return '{"denied":"identity"}';
    return brokerRelease(entity,id,task,'','',operation,phase);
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
        onClose:id=>{peers.delete(id); challenges.delete(id);}, onError:(_e,id)=>peers.get(id)?.close(),
        onData:(data,index)=>{
            const socket=peers.get(index);
            if (!socket || !data) return;
            let response='{"denied":"identity"}';
            try {
                const request=JSON.parse(data.toString('utf8'));
                const {entity,task,ticket,order,sig}=request;
                const id=String(socket.sessionKey.id);
                if (request.type === "challenge" || request.type === "claim") {
                    response=remoteResponse(index,id,request);
                } else if (!remoteEntities.has(entity) && Object.hasOwn(verifier,entity) && crypto.verify(null,proofMessage(entity,id,task,ticket,order),
                    verifier[entity],Buffer.from(sig,'base64'))) {
                    response=brokerRelease(entity,id,task,ticket,order,'first_available','commit');
                }
            } catch { response='{"denied":"invalid_request"}'; }
            socket.send(Buffer.from(response));
        }
    }));
}
function close(id) { clients.get(id)?.socket.close(); return 'closed'; }
function connectionTiming(id) { return clients.get(id).timing; }
module.exports={init,privilege,listen,connect,connectionTiming,exchange,remoteRequest,close};
