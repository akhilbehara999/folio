const surface = document.querySelector('#surface');
const status = document.querySelector('#status');
const query = new URLSearchParams(location.search);
const start = Math.max(0, Number.parseInt(query.get('page'), 10) || 0);

function publish(index, count) {
    status.hidden = true;
    document.title = `folio:${index}:${count}`;
}

function animateTurn(element, direction, effect = "") {
    if (!direction || matchMedia('(prefers-reduced-motion: reduce)').matches) return;
    element.getAnimations().forEach(animation => animation.cancel());
    if (effect === 'cut') return;
    if (effect === 'fade') {
        element.animate([{opacity:0},{opacity:1}],{duration:320});
        return;
    }
    const [kind,dir] = effect.split('-');
    if (kind === 'push' || kind === 'wipe') {
        const edge = {l:'0 0 0 100%',r:'0 100% 0 0',u:'100% 0 0 0',d:'0 0 100% 0'}[dir];
        const shift = {l:'100% 0',r:'-100% 0',u:'0 100%',d:'0 -100%'}[dir];
        const frames = kind==='wipe' ? [{clipPath:'inset('+edge+')'},{clipPath:'inset(0)'}]
            : [{translate:shift},{translate:'0 0'}];
        element.animate(frames,{duration:300,easing:'ease-out'});
        return;
    }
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

    window.folioContents = () => pages.map((page,i) => {
        const heading = page.querySelector('h1,h2,h3,[class*="heading"]') ||
            [...page.querySelectorAll('p')].find(el => el.textContent.trim());
        return heading?.textContent.trim().slice(0,80) || 'Page '+(i+1);
    });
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

    const strip = document.createElement('nav');
    strip.id = 'filmstrip';
    strip.hidden = true;
    document.body.append(strip);
    const thumbnails = new Map();
    const visible = new IntersectionObserver(entries => {
        for (const entry of entries) {
            const button=entry.target;
            if(entry.isIntersecting && !thumbnails.has(button)){
                const thumb=viewer.renderThumbnailToContainer(Number(button.value),button,{width:112,height:72});
                if(thumb) thumbnails.set(button,thumb);
            } else if(!entry.isIntersecting && thumbnails.has(button)){
                thumbnails.get(button).dispose();
                thumbnails.delete(button);
            }
        }
    },{root:strip,rootMargin:'120px'});
    window.toggleStrip = () => {
        if(!strip.childElementCount){
            for(let i=0;i<viewer.slideCount;i++){
                const button=document.createElement('button');
                button.value=i;
                button.textContent=String(i+1);
                button.setAttribute('aria-label','Slide '+(i+1));
                button.onclick=()=>window.folioGoToPage(i);
                strip.append(button);
                visible.observe(button);
            }
        }
        strip.hidden=!strip.hidden;
        selectSlide(viewer.currentSlideIndex);
        return !strip.hidden;
    };
    function selectSlide(index){
        if(strip.hidden)return;
        strip.querySelector('[aria-current]')?.removeAttribute('aria-current');
        const item=strip.children[index];
        if(!item)return;
        item.setAttribute('aria-current','true');
        strip.scrollLeft=item.offsetLeft-(strip.clientWidth-item.offsetWidth)/2;
    }
    let request = 0;
    window.folioGoToPage = async index => {
        if (index < 0 || index >= viewer.slideCount) return;
        const ticket = ++request;
        const previous = viewer.currentSlideIndex;
        try {
            const transition = fetch('./transition/'+index)
                .then(r=>r.ok?r.text():'').catch(()=>'');
            await viewer.goToSlide(index);
            const effect = await transition;
            if (ticket === request) {
                selectSlide(index);
                animateTurn(deck, Math.sign(index - previous),effect);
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
