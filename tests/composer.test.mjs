import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { stripTypeScriptTypes } from 'node:module';
import { randomUUID } from 'node:crypto';
import * as p from '../entry/src/main/ets/services/protocol.ts';
import * as names from '../entry/src/main/ets/attachments/fileTypes.ts';

const vision={slug:'alpha',visibility:'list',default_reasoning_level:'medium',
  supported_reasoning_levels:[{effort:'low'},{effort:'medium'},{effort:'high'}],input_modalities:['text','image']};
const textOnly={slug:'beta',visibility:'list',supported_reasoning_efforts:['none','low'],input_modalities:['text']};
const user={role:'user', content:'分析图片和文件', filenames:['image.jpg','文档.pdf']};
const photo={id:'a',mime:'image/jpeg',name:'image.jpg',bytes:3,data:'data:image/jpeg;base64,YWJj'};
const doc={id:'b',mime:'application/pdf',name:'文档.pdf',bytes:3,data:'data:application/pdf;base64,MTIz'};

test('模型目录独立选项、未知等级、恢复和过期值',()=>{
  const models=p.catalog(JSON.stringify({models:[vision,textOnly]}));
  assert.deepEqual(p.levels(models[0]),['low','medium','high']);
  assert.deepEqual(p.levels(models[1]),['none','low']);
  assert.deepEqual(p.levels({supportedReasoningEfforts:[{effort:'max'},'max','turbo',null,'!']}),['max','turbo']);
  assert.deepEqual(p.levels({slug:'no-level'}),[]);
  assert.equal(p.defaultTitle(vision),'默认（中）');
  assert.equal(p.restoreEffort(vision,'high'),'high');
  assert.equal(p.restoreEffort(textOnly,'high'),'');
  assert.equal(p.restoreEffort(textOnly,'none'),'none');
  assert.equal(p.effortTitle('xhigh'),'超高');
  assert.notEqual(p.effortKey('a','x'),p.effortKey('b','x'));
  assert.notEqual(p.effortKey('a','x'),p.effortKey('a','y'));
  assert.notEqual(p.effortKey('a:x','y'),p.effortKey('a','x:y'));
});

test('混合附件编码为 Responses 输入，不向历史写入二进制，默认省略 reasoning',()=>{
  const files=[photo,doc];
  const body=JSON.parse(p.payload('alpha',[user],'high',files));
  assert.deepEqual(body.reasoning,{effort:'high'});
  assert.deepEqual(body.input[0].content,[
    {type:'input_text',text:user.content},
    {type:'input_image',image_url:photo.data},
    {type:'input_file',filename:doc.name,file_data:doc.data}
  ]);
  assert.equal(body.input[0].filenames,undefined);
  assert.equal(body.store,false);
  const next=p.payload('alpha',[user,{role:'assistant',content:'回答'},{role:'user',content:'继续'}]);
  assert.doesNotMatch(next,/base64|filenames|reasoning|文档\.pdf/);
  assert.doesNotMatch(JSON.stringify(user),/base64/);
});

test('附件数量、大小、空文件、模型限制和错误分流',()=>{
  assert.throws(()=>p.checkAttachments(Array(5).fill(doc)),/count/);
  assert.throws(()=>p.checkAttachments([{...doc,bytes:p.MAX_BYTES},photo]),/size/);
  assert.throws(()=>p.checkAttachments([{...doc,bytes:0}]),/file/);
  assert.throws(()=>p.checkAttachments([photo],textOnly),/vision/);
  p.checkAttachments([photo,doc],vision);
  p.checkAttachments([doc],textOnly);
  assert.equal(p.serviceFailure(400,'{"error":{"param":"reasoning.effort"}}').message,'effort');
  assert.equal(p.serviceFailure(413,'').message,'large');
  assert.equal(p.serviceFailure(400,'{"error":{"code":"invalid_image"}}').message,'unsupported');
});

test('文件名和类型处理',()=>{
  assert.equal(names.displayName('file://docs/test/%E6%B5%8B%E8%AF%95.PDF'),'测试.PDF');
  assert.equal(names.displayName('123%2Fabc.txt'),'abc.txt');
  assert.equal(names.fileType('x.DOCX'),'application/vnd.openxmlformats-officedocument.wordprocessingml.document');
  assert.equal(names.fileType('x.dll'),'');
  assert.equal(names.uploadName('demo.ets',names.fileType('demo.ets')),'demo.ets.txt');
  assert.equal(names.uploadName('x.heic','image/jpeg'),'x.jpg');
});

test('模拟鸿蒙文件选择器、分段读取、拍照临时文件回收、相册处理与取消',async()=>{
  const src=readFileSync(new URL('../entry/src/main/ets/attachments/Attachments.ets',import.meta.url),'utf8');
  const bytes=Buffer.alloc(1255809);
  for(let i=0;i<bytes.length;i++) bytes[i]=i%251;
  let index=0,mode='ok',removed=[],closes=0,packed=0,rotation=0;
  const fs={
    OpenMode:{READ_ONLY:0,CREATE:1,READ_WRITE:2},
    async open(path){index=0;return {fd:3,name:path}},
    async stat(){return {size:bytes.length}},
    async close(){closes++},
    async unlink(path){removed.push(path)},
    async read(fd,chunk){
      const size=Math.min(259003,chunk.byteLength,bytes.length-index);
      new Uint8Array(chunk).set(bytes.subarray(index,index+size));
      index+=size;
      return size;
    }
  };
  const ctx={cacheDir:'/sandbox/tmp'};
  const mocks={...p,...names,fs,deviceInfo:{sdkApiVersion:18},
    fileUri:{getUriFromPath:path=>path},
    util:{generateRandomUUID:randomUUID,Base64Helper:class{async encodeToString(data){return Buffer.from(data).toString('base64')}}},
    picker:{DocumentSelectOptions:class{},DocumentViewPicker:class{async select(){return ['demo.pdf']}}},
    photoAccessHelper:{PhotoSelectOptions:class{},PhotoViewMIMETypes:{IMAGE_TYPE:'image'},
      PhotoViewPicker:class{async select(){return {photoUris:['example.heic']}}}},
    camera:{CameraPosition:{CAMERA_POSITION_BACK:1}},
    cameraPicker:{PickerMediaType:{PHOTO:'photo'},async pick(c,types,profile){
      assert.equal(c,ctx);
      assert.match(profile.saveUri,/^\/sandbox\/tmp\/photo-/);
      if(mode==='error') throw new Error('test');
      return {resultCode:mode==='cancel'?-1:0};
    }},
    image:{PropertyKey:{ORIENTATION:'Orientation'},createImageSource(){return {
      async getImageInfo(){return {size:{width:4096,height:3072}}},
      async getImageProperty(){return 'Right-top'},
      async createPixelMap(opts){assert.deepEqual(opts.desiredSize,{width:2048,height:1536});
        return {async rotate(angle){rotation=angle},async release(){}}},
      async release(){}
    }},createImagePacker(){return {async packToData(){packed++;return Uint8Array.of(1,2,3).buffer},async release(){}}}}
  };
  globalThis.__attachmentMocks=mocks;
  const js=stripTypeScriptTypes(src.replace(/import\s*\{[^}]+\}\s*from\s*'[^']+';/g,''));
  const entry='const {'+Object.keys(mocks).join(',')+'}=globalThis.__attachmentMocks;\n'+js;
  const {pickAttachments}=await import('data:text/javascript;base64,'+Buffer.from(entry).toString('base64'));
  delete globalThis.__attachmentMocks;
  const [picked]=await pickAttachments(ctx,'file',[]);
  assert.ok(picked.data==='data:application/pdf;base64,'+bytes.toString('base64'));
  const [pic]=await pickAttachments(ctx,'camera',[picked]);
  assert.equal(pic.data,'data:image/jpeg;base64,AQID');
  assert.equal(rotation,90);
  assert.equal((await pickAttachments(ctx,'album',[]))[0].name,'example.jpg');
  mode='cancel';
  assert.deepEqual(await pickAttachments(ctx,'camera',[]),[]);
  mode='error';
  await assert.rejects(pickAttachments(ctx,'camera',[]),/test/);
  assert.equal(removed.length,3);
  assert.equal(packed,2);
  assert.equal(closes,6);
});
