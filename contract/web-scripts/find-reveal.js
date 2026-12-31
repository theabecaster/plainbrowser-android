const ensureStyle = () => {
  if (globalThis.__plainFindStyled === document) return;
  globalThis.__plainFindStyled = document;
  const css = '::highlight(plain-find){background-color:rgba(255,204,0,0.38);}'
    + '::highlight(plain-find-current){background-color:rgb(255,204,0);color:black;}';
  try {
    const sheet = new CSSStyleSheet();
    sheet.replaceSync(css);
    document.adoptedStyleSheets = [...document.adoptedStyleSheets, sheet];
  } catch (e) {
    const style = document.createElement('style');
    style.textContent = css;
    (document.head || document.documentElement).appendChild(style);
  }
};
const highlights = (globalThis.CSS && CSS.highlights) ? CSS.highlights : null;
const state = globalThis.__plainFind;
const range = state && state.ranges[index];
if (!range || !range.startContainer.isConnected) return false;
const element = range.startContainer.parentElement;
if (!element) return false;
element.scrollIntoView({ block: 'center', inline: 'nearest', behavior: 'smooth' });
if (highlights && globalThis.Highlight) {
  ensureStyle();
  highlights.set('plain-find-current', new Highlight(range));
}
return true;