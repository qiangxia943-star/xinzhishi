'use strict';
const container = document.getElementById('paper');
document.documentElement.dataset.theme = new URLSearchParams(location.search).get('theme') === 'dark' ? 'dark' : 'light';

// Some producers omit saved page boundaries. Split overflowing sheets at block
// boundaries, keeping the rows of each vertical merge on the same sheet.
function paginate(page) {
  const article = page.querySelector(':scope > article');
  if (!article) return;
  const style = getComputedStyle(page);
  const height = parseFloat(style.minHeight);
  if (!height || page.offsetHeight <= height + 1) return;
  const capacity = height - parseFloat(style.paddingTop) - parseFloat(style.paddingBottom);
  if (capacity < 100) return;
  const blocks = [];
  for (const node of article.children) {
    const css = getComputedStyle(node);
    const size = node.offsetHeight + parseFloat(css.marginTop) + parseFloat(css.marginBottom);
    if (node.tagName !== 'TABLE' || size <= capacity || node.rows.length < 2) {
      blocks.push({node, size});
      continue;
    }
    let group = [], last = 0, pixels = 0;
    for (const row of node.rows) {
      group.push(row);
      pixels += row.offsetHeight;
      for (const cell of row.cells) last = Math.max(last, row.rowIndex + cell.rowSpan - 1);
      if (row.rowIndex >= last) {
        blocks.push({node, rows: group, size: pixels});
        group = [];
        pixels = 0;
      }
    }
    if (group.length) blocks.push({node, rows: group, size: pixels});
  }
  const template = page.cloneNode(false);
  for (const child of page.children) template.append(child.cloneNode(child !== article));
  article.replaceChildren();
  let sheet = page, body = article, used = 0, table, previous;
  for (const block of blocks) {
    if (used && used + block.size > capacity) {
      const next = template.cloneNode(true);
      sheet.after(next);
      sheet = next;
      body = sheet.querySelector(':scope > article');
      used = 0;
      previous = null;
    }
    if (block.rows) {
      if (previous !== block.node) {
        table = block.node.cloneNode(false);
        for (const col of block.node.querySelectorAll(':scope > colgroup')) table.append(col.cloneNode(true));
        body.append(table);
      }
      table.append(...block.rows);
    } else {
      body.append(block.node);
    }
    used += block.size;
    previous = block.node;
  }
}

async function preview() {
  const response = await fetch('/doc/current.docx');
  if (!response.ok) throw new Error('Document unavailable');
  const blob = await response.blob();
  await docx.renderAsync(blob, container, null, {
    breakPages: true,
    ignoreLastRenderedPageBreak: false,
    ignoreWidth: false,
    ignoreHeight: false,
    renderHeaders: true,
    renderFooters: true,
    renderEmbeddedFonts: true,
    ignoreFonts: false,
    renderAltChunks: false,
    inWrapper: true
  });
  for (const link of container.querySelectorAll('a[href]')) {
    if (!/^https?:\/\//i.test(link.getAttribute('href'))) link.removeAttribute('href');
    link.removeAttribute('target');
  }
  await document.fonts.ready;
  // OOXML supplies image extents. Avoid decoding every off-screen bitmap before first paint.
  for (const image of document.images) image.decoding = 'async';
  const originals = container.querySelectorAll('section.docx');
  for (const page of originals) {
    const body = page.querySelector('article');
    // Adjacent explicit and saved breaks can create an empty intermediate sheet.
    if (originals.length > 1 && body && !body.textContent.trim() && !body.querySelector('img,svg,table,math')) {
      page.remove();
    } else {
      paginate(page);
    }
  }
  const pages = Array.from(container.querySelectorAll('section.docx'));
  if (!pages.length) throw new Error('No pages');
  const width = Math.max(...pages.map(page => Math.max(page.offsetWidth, page.scrollWidth)));
  // Tables can make a sheet taller than its declared size. Fit the largest
  // rendered sheet on A4, leaving room for the footer and print font reflow.
  const height = Math.max(...pages.map(page => Math.max(page.offsetHeight, page.scrollHeight)));
  const pixelsPerMm = 96 / 25.4;
  const printScale = Math.min(0.94, 0.98 * pixelsPerMm * Math.min(210 / width, 297 / height));
  container.style.setProperty('--print-scale', printScale);
  function fitWidth() {
    // Android WebView can expand the root viewport to include overflowing paper.
    // The unzoomed body's content box stays at the available width during pinch zoom.
    const style = getComputedStyle(document.body);
    const available = document.body.clientWidth - parseFloat(style.paddingLeft) - parseFloat(style.paddingRight);
    if (available > 2 && width > 0) container.style.zoom = Math.min(1, (available - 2) / width);
  }
  fitWidth();
  window.addEventListener('resize', fitWidth);
  requestAnimationFrame(() => { document.title = 'DOCX_READY:' + pages.length; });
}
preview().catch(error => { document.title = 'DOCX_ERROR:' + String(error.message).slice(0, 100); });
