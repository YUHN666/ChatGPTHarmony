const MIME: Record<string, string> = {
  'pdf': 'application/pdf', 'txt': 'text/plain', 'md': 'text/markdown', 'csv': 'text/csv',
  'json': 'application/json', 'html': 'text/html', 'xml': 'application/xml', 'rtf': 'application/rtf',
  'doc': 'application/msword', 'xls': 'application/vnd.ms-excel', 'ppt': 'application/vnd.ms-powerpoint',
  'docx': 'application/vnd.openxmlformats-officedocument.wordprocessingml.document',
  'xlsx': 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',
  'pptx': 'application/vnd.openxmlformats-officedocument.presentationml.presentation',
  'odt': 'application/vnd.oasis.opendocument.text', 'ods': 'application/vnd.oasis.opendocument.spreadsheet',
  'odp': 'application/vnd.oasis.opendocument.presentation',
  'jpg': 'image/jpeg', 'jpeg': 'image/jpeg', 'png': 'image/png', 'webp': 'image/webp',
  'heic': 'image/heic', 'heif': 'image/heif', 'bmp': 'image/bmp'
};
const CODE: string[] = ['c','cpp','cc','h','hpp','js','jsx','ts','tsx','ets','css','java','py','rb','go',
  'rs','sql','log','cs','sh','kt','swift','php','yaml','yml','toml','tex','m','vue','dart'];

export function displayName(raw: string): string {
  let name = raw;
  try {
    name = decodeURIComponent(name);
  } catch {
    // A literal '%' is valid in a local filename.
  }
  return name.split(/[\\/]/).pop()?.replace(/[\u0000-\u001f\u007f\u202a-\u202e\u2066-\u2069]/g, '').trim() || '附件';
}

export function fileType(name: string): string {
  const ext = name.slice(name.lastIndexOf('.') + 1).toLowerCase();
  if (name.lastIndexOf('.') < 1) return '';
  if (CODE.includes(ext)) return 'text/plain';
  return Object.keys(MIME).includes(ext) ? MIME[ext] : '';
}

export function uploadName(name: string, type: string): string {
  if (type === 'image/jpeg') return name.replace(/\.[^.]+$/, '') + '.jpg';
  if (type === 'text/plain' && !name.toLowerCase().endsWith('.txt')) return name + '.txt';
  return name;
}

export function fileSize(bytes: number): string {
  return bytes >= 1048576 ? (bytes / 1048576).toFixed(1) + ' MB' : Math.max(1, Math.ceil(bytes / 1024)) + ' KB';
}
