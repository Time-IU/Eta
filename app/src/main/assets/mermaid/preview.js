'use strict';

(() => {
  const maxSourceBytes = 24 * 1024;
  const maxSvgBytes = 512 * 1024;
  const frontMatterStart = /^---[^\S\n]*(?:\n|$)/;
  const frontMatterEnd = /^[^\S\n]*---[^\S\n]*(?:\n|$)/m;
  const directive = /%%\s*\{[\s\S]*?\}\s*%%/g;

  function stripConfig(source) {
    let text = source.replace(/^\uFEFF/, '').replace(/\r\n?/g, '\n').trim();
    // Peel headers again after directive removal so stripping cannot expose another config block.
    text = text.replace(directive, '').trimStart();
    for (let start; (start = frontMatterStart.exec(text));) {
      const rest = text.slice(start[0].length);
      const end = frontMatterEnd.exec(rest);
      if (!end) throw new Error('Unterminated front matter');
      text = rest.slice(end.index + end[0].length).trimStart();
    }
    if (!text || /%%\s*\{/.test(text)) throw new Error('Empty diagram or malformed directive');
    return text;
  }

  window.etaRenderMermaid = async (encoded, dark) => {
    const body = document.body;
    if (body.dataset.previewState) return;
    body.dataset.previewState = 'working';
    const stage = document.getElementById('stage');
    const image = document.getElementById('preview');
    let url;
    try {
      if (encoded.length > Math.ceil(maxSourceBytes / 3) * 4) throw new Error('Source too large');
      const bytes = Uint8Array.from(atob(encoded), c => c.charCodeAt(0));
      if (bytes.length > maxSourceBytes) throw new Error('Source too large');
      const code = stripConfig(new TextDecoder('utf-8', {fatal: true}).decode(bytes));
      mermaid.initialize({
        startOnLoad: false,
        securityLevel: 'strict',
        suppressErrorRendering: true,
        maxTextSize: maxSourceBytes,
        maxEdges: 250,
        theme: dark ? 'dark' : 'default',
        htmlLabels: false,
        flowchart: {htmlLabels: false},
      });
      const {svg} = await mermaid.render('eta-diagram', code, stage);
      if (svg.length > maxSvgBytes) throw new Error('Diagram too large');
      const documentSvg = new DOMParser().parseFromString(svg, 'image/svg+xml');
      const root = documentSvg.documentElement;
      if (root.localName !== 'svg' || root.namespaceURI !== 'http://www.w3.org/2000/svg' ||
          documentSvg.doctype || root.querySelector('parsererror') ||
          root.getElementsByTagNameNS('*', 'foreignObject').length > 0) {
        throw new Error('Diagram is not plain SVG');
      }
      const [, , width, height] = (root.getAttribute('viewBox') || '').trim().split(/[\s,]+/).map(Number);
      if (!(width > 0 && width <= 32768 && height > 0 && height <= 32768)) {
        throw new Error('Invalid diagram dimensions');
      }
      const blob = new Blob([svg], {type: 'image/svg+xml'});
      if (blob.size > maxSvgBytes) throw new Error('Diagram too large');
      // Display as an inert image, not as live markup; never call bindFunctions.
      url = URL.createObjectURL(blob);
      image.src = url;
      await image.decode();
      image.hidden = false;
      body.dataset.previewState = 'ready';
    } catch (_) {
      image.removeAttribute('src');
      body.dataset.previewState = 'failed';
    } finally {
      if (url) URL.revokeObjectURL(url);
      stage.replaceChildren();
    }
  };
})();
