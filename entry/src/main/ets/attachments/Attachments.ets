import { common } from '@kit.AbilityKit';
import { util } from '@kit.ArkTS';
import { deviceInfo } from '@kit.BasicServicesKit';
import { fileIo as fs, fileUri, picker } from '@kit.CoreFileKit';
import { photoAccessHelper } from '@kit.MediaLibraryKit';
import { camera, cameraPicker } from '@kit.CameraKit';
import { image } from '@kit.ImageKit';
import { Attachment, MAX_BYTES, MAX_FILES, checkAttachments } from '../services/protocol';
import { displayName, fileType, uploadName } from './fileTypes';

async function readFile(fd: number, size: number): Promise<ArrayBuffer> {
  const data = new ArrayBuffer(size);
  const bytes = new Uint8Array(data);
  let position = 0;
  while (position < size) {
    const chunk = new ArrayBuffer(Math.min(512 * 1024, size - position));
    const length = await fs.read(fd, chunk);
    if (!length) throw new Error('file');
    bytes.set(new Uint8Array(chunk, 0, length), position);
    position += length;
  }
  return data;
}

// Decode only the display resolution. Packing the pixels removes camera metadata.
async function photo(fd: number): Promise<ArrayBuffer> {
  const source = image.createImageSource(fd);
  try {
    const info = await source.getImageInfo();
    const scale = Math.min(1, 2048 / Math.max(info.size.width, info.size.height));
    const size: image.Size = {
      width: Math.max(1, Math.round(info.size.width * scale)),
      height: Math.max(1, Math.round(info.size.height * scale))
    };
    const orientation = await source.getImageProperty(image.PropertyKey.ORIENTATION)
      .catch(() => '');
    const pixel = await source.createPixelMap({ desiredSize: size, editable: true });
    try {
      if (['Right-top', '6', 'Left-top', '5'].includes(orientation)) await pixel.rotate(90);
      if (['Bottom-right', '3', 'Bottom-left', '4'].includes(orientation)) await pixel.rotate(180);
      if (['Left-bottom', '8', 'Right-bottom', '7'].includes(orientation)) await pixel.rotate(270);
      if (['Top-right', '2', 'Bottom-left', '4', 'Left-top', '5', 'Right-bottom', '7'].includes(orientation)) {
        await pixel.flip(true, false);
      }
      const packer = image.createImagePacker();
      try {
        const options: image.PackingOption = { format: 'image/jpeg', quality: 90 };
        if (deviceInfo.sdkApiVersion >= 13) return await packer.packToData(pixel, options);
        return await packer.packing(pixel, options);
      } finally {
        await packer.release();
      }
    } finally {
      await pixel.release();
    }
  } finally {
    await source.release();
  }
}

async function prepare(uri: string, asPhoto: boolean, remaining: number, label: string = ''): Promise<Attachment> {
  const file = await fs.open(uri, fs.OpenMode.READ_ONLY);
  try {
    const name = label || displayName(file.name || uri);
    let mime = asPhoto ? 'image/jpeg' : fileType(name);
    if (!mime) throw new Error('format');
    const size = (await fs.stat(file.fd)).size;
    const picture = mime.startsWith('image/');
    if (size <= 0) throw new Error('file');
    if (size > (picture ? 40 * 1024 * 1024 : remaining)) throw new Error(picture ? 'photoSize' : 'size');
    const data = picture ? await photo(file.fd) : await readFile(file.fd, size);
    if (data.byteLength > remaining) throw new Error('size');
    if (picture) mime = 'image/jpeg';
    const encoded = await new util.Base64Helper().encodeToString(new Uint8Array(data));
    return {
      id: util.generateRandomUUID(), name: uploadName(name, mime), mime: mime,
      bytes: data.byteLength, data: 'data:' + mime + ';base64,' + encoded
    };
  } finally {
    await fs.close(file);
  }
}

async function capture(context: common.UIAbilityContext, remaining: number): Promise<Attachment[]> {
  const path = context.cacheDir + '/photo-' + util.generateRandomUUID() + '.jpg';
  const file = await fs.open(path, fs.OpenMode.CREATE | fs.OpenMode.READ_WRITE);
  try {
    await fs.close(file);
    const profile: cameraPicker.PickerProfile = {
      cameraPosition: camera.CameraPosition.CAMERA_POSITION_BACK, saveUri: fileUri.getUriFromPath(path)
    };
    const result = await cameraPicker.pick(context, [cameraPicker.PickerMediaType.PHOTO], profile);
    if (result.resultCode !== 0) return [];
    return [await prepare(path, true, remaining, '拍照-' + Date.now().toString() + '.jpg')];
  } finally {
    await fs.unlink(path).catch(() => {});
  }
}

export async function pickAttachments(context: common.UIAbilityContext, mode: string,
  current: Attachment[]): Promise<Attachment[]> {
  const count = MAX_FILES - current.length;
  if (count < 1) throw new Error('count');
  let remaining = MAX_BYTES;
  for (const file of current) remaining -= file.bytes;
  if (mode === 'camera') return capture(context, remaining);
  let uris: string[] = [];
  if (mode === 'album') {
    const options = new photoAccessHelper.PhotoSelectOptions();
    options.MIMEType = photoAccessHelper.PhotoViewMIMETypes.IMAGE_TYPE;
    options.maxSelectNumber = count;
    const result = await new photoAccessHelper.PhotoViewPicker().select(options);
    uris = result.photoUris;
  } else {
    const options = new picker.DocumentSelectOptions();
    options.maxSelectNumber = count;
    uris = await new picker.DocumentViewPicker(context).select(options);
  }
  const picked: Attachment[] = [];
  for (const uri of uris) {
    const file = await prepare(uri, mode === 'album', remaining);
    remaining -= file.bytes;
    picked.push(file);
  }
  checkAttachments(current.concat(picked));
  return picked;
}
