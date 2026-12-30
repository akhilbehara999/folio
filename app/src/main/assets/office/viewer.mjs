const surface = document.querySelector('#surface');
const status = document.querySelector('#status');
const query = new URLSearchParams(location.search);
const start = Math.max(0, Number.parseInt(query.get('page'), 10) || 0);

function publish(index, count) {
    status.hidden = true;
    document.title = `folio:${index}:${count}`;
}

function animateTurn(element, direction) {
    if (!direction || matchMedia('(prefers-reduced-motion: reduce)').matches) return;
    element.getAnimations().forEach(animation => animation.cancel());
    element.animate([
        { opacity: 0.8, translate: `${24 * direction}px 0` },
        { opacity: 1, translate: '0 0' },
    ], { duration: 235, easing: 'cubic-bezier(.2,.8,.2,1)' });
}

function reportError(message) {
    status.textContent = message;
    status.hidden = false;
    document.title = 'folio:error';
}

function loadScript(src) {
    return new Promise((resolve, reject) => {
        const script = document.createElement('script');
        script.src = src;
        script.onload = resolve;
        script.onerror = reject;
        document.head.append(script);
    });
}

async function word(buffer) {
    await loadScript('./vendor/jszip.js');
    await loadScript('./vendor/docx-preview.js');

    const frame = document.createElement('div');
    frame.id = 'sheet';
    const paper = document.createElement('div');
    paper.id = 'paper';
    frame.append(paper);
    surface.append(frame);

    await window.docx.renderAsync(buffer, paper, undefined, {
        breakPages: true,
        ignoreLastRenderedPageBreak: false,
        renderAltChunks: false,
    });
    const pages = [...paper.querySelectorAll('.docx-wrapper > section.docx')];
    if (!pages.length) throw new Error('Empty document');

    let current = null;
    let currentIndex = -1;
    let whole = false;
    window.mobileReading = size => {
        whole=false; paper.classList.toggle("mobile",size>0);
        paper.style.setProperty("--read-size",size+"px"); fitPage();
    };
    window.folioFit = value => { whole = value; fitPage(); window.scrollTo(0, 0); };
    function fitPage() {
        if (!current) return;
        const width = current.offsetWidth;
        const scale = Math.min(frame.clientWidth / Math.max(1, width),
            whole ? (document.documentElement.clientHeight - 12) / Math.max(1, current.offsetHeight) : Infinity);
        paper.style.setProperty('--paper-scale', scale);
        paper.style.setProperty('--paper-left', `${Math.max(0, (frame.clientWidth - width * scale) / 2)}px`);
        frame.style.height = `${Math.ceil(current.offsetHeight * scale)}px`;
    }

    const observer = new ResizeObserver(fitPage);
    window.addEventListener('resize', fitPage);
    window.folioGoToPage = index => {
        if (!pages[index]) return;
        observer.disconnect();
        current = pages[index];
        pages.forEach(page => { page.hidden = page !== current; });
        fitPage();
        observer.observe(current);
        window.scrollTo(0, 0);
        if (currentIndex >= 0) animateTurn(frame, Math.sign(index - currentIndex));
        currentIndex = index;
        publish(index, pages.length);
    };
    window.folioGoToPage(Math.min(start, pages.length - 1));
}

async function slides(buffer) {
    document.body.classList.add('slides');
    const { PptxViewer, RECOMMENDED_ZIP_LIMITS } = await import('./vendor/pptx-renderer.mjs');
    const deck = document.createElement('div');
    deck.id = 'deck';
    surface.append(deck);

    const viewer = new PptxViewer(deck, {
        fitMode: 'contain',
        zipLimits: RECOMMENDED_ZIP_LIMITS,
        lazySlides: true,
        lazyMedia: true,
        externalMedia: 'block',
        pdfjs: false,
    });
    window.addEventListener('pagehide', () => viewer.destroy(), { once: true });
    await viewer.open(buffer, { renderMode: 'slide' });
    if (!viewer.slideCount) throw new Error('Empty presentation');
    function fitSlide() {
        const available = Math.max(1, document.documentElement.clientHeight);
        deck.style.maxWidth = `${Math.floor(available * viewer.slideWidth / Math.max(1, viewer.slideHeight))}px`;
    }
    fitSlide();
    window.addEventListener('resize', fitSlide);

    let request = 0;
    window.folioGoToPage = async index => {
        if (index < 0 || index >= viewer.slideCount) return;
        const ticket = ++request;
        const previous = viewer.currentSlideIndex;
        try {
            await viewer.goToSlide(index);
            if (ticket === request) {
                animateTurn(deck, Math.sign(index - previous));
                publish(index, viewer.slideCount);
            }
        } catch {
            if (ticket === request) reportError('This slide couldn’t be displayed.');
        }
    };
    if (start === 0) publish(0, viewer.slideCount);
    else await window.folioGoToPage(Math.min(start, viewer.slideCount - 1));
}

try {
    const response = await fetch('./document');
    if (!response.ok) throw new Error('Document unavailable');
    const buffer = await response.arrayBuffer();
    if (query.get('format') === 'slides') await slides(buffer);
    else await word(buffer);
} catch (error) {
    console.error(error);
    reportError('Folio couldn’t display this file. It may be damaged or password protected.');
}
