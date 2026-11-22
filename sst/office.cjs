// JSON-lines application interface for a separately provisioned Mac entity. One reply per input.
const readline = require('node:readline');
console.log = console.warn = console.debug = console.error = () => {};
const transport = require('../.local/assets/transport.cjs');
const [directory, port] = process.argv.slice(2);
transport.init(directory,'127.0.0.1');
const address = Number(port);
if (!Number.isInteger(address) || address < 1 || address > 65535) throw Error('Invalid local peer port');

async function choose(offers) {
    const choices = ['first_available','prepare_invitation','finish'];
    const names = offers.map(offer => offer.operation);
    const messages = [
        {role:'system',content:'Choose one available approved tool. Use first_available before prepare_invitation when both are available. Use finish only when the list is empty. Return JSON with one tool.'},
        {role:'user',content:'Available: first_available, prepare_invitation'},
        {role:'assistant',content:'{"tool":"first_available"}'},
        {role:'user',content:'Available: prepare_invitation'},
        {role:'assistant',content:'{"tool":"prepare_invitation"}'},
        {role:'user',content:'Available: '+(names.join(', ') || '(empty)')}
    ];
    const schema = {type:'object',properties:{tool:{type:'string',enum:choices}},required:['tool'],additionalProperties:false};
    const start = performance.now();
    const response = await fetch('http://127.0.0.1:28182/v1/chat/completions',{method:'POST',
        headers:{'Content-Type':'application/json'},body:JSON.stringify({messages,temperature:0,seed:7,max_tokens:32,
            response_format:{type:'json_schema',json_schema:{name:'call',strict:true,schema}}})});
    if (!response.ok) throw Error('Local inference failed: '+response.status);
    const raw = (await response.json()).choices[0].message.content;
    return {raw,operation:JSON.parse(raw).tool,available:names,inference_ms:performance.now()-start};
}
async function command(input) {
    switch (input.cmd) {
    case 'open': {
        const session=await transport.connect(address);
        return {session,...transport.connectionTiming(session)};
    }
    case 'close': return {status:transport.close(input.session)};
    case 'call': {
        const start=performance.now();
        const wire=await transport.remoteRequest(input.session,input.task,input.operation,input.phase || 'commit');
        return {wire,elapsed_ms:performance.now()-start};
    }
    case 'model': {
        const records=[];
        for(let i=0;i<3;i++) {
            const wire=await transport.remoteRequest(input.session,'','list_grants');
            const offers=JSON.parse(wire).offers;
            const proposal=await choose(offers);
            const record={proposal,offers_wire:wire};
            records.push(record);
            if(proposal.operation==='finish' || !offers.some(item=>item.operation===proposal.operation)) break;
            const offer=offers.find(item=>item.operation===proposal.operation);
            record.arguments={task:offer.task,operation:offer.operation};
            record.wire=await transport.remoteRequest(input.session,offer.task,offer.operation);
        }
        return {records};
    }
    default: throw Error('Unknown command');
    }
}
readline.createInterface({input:process.stdin}).on('line',async line=>{
    let id;
    try {
        const input=JSON.parse(line); id=input.id;
        process.stdout.write(JSON.stringify({id,...await command(input)})+'\n');
    } catch(error) {
        process.stdout.write(JSON.stringify({id,error:error.message})+'\n');
    }
});
