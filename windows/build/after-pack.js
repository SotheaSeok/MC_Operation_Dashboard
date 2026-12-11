// Sets the icon and version info on the packed .exe.
// (electron-builder's own exe editing is turned off with signAndEditExecutable=false,
//  because it downloads winCodeSign, which fails on PCs without symlink rights.)
const path = require('path');

exports.default = async function afterPack(context) {
  if (context.electronPlatformName !== 'win32' || process.platform !== 'win32') return;
  const { rcedit } = await import('rcedit');
  const info = context.packager.appInfo;
  const exe = path.join(context.appOutDir, `${info.productFilename}.exe`);
  const ver = info.version;
  await rcedit(exe, {
    icon: path.join(context.packager.projectDir, 'icon.ico'),
    'file-version': ver,
    'product-version': ver,
    'version-string': {
      ProductName: info.productName,
      FileDescription: info.productName,
      CompanyName: 'MARUNIX (CAMBODIA) Co., Ltd',
      OriginalFilename: `${info.productFilename}.exe`,
      LegalCopyright: 'MARUNIX (CAMBODIA) Co., Ltd'
    }
  });
  console.log(`  - icon and version ${ver} set on ${path.basename(exe)}`);
};
