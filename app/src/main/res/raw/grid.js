(() => {
    const table = document.querySelector('table');
    if (!table) return;
    const frame = document.createElement('div');
    table.before(frame);
    frame.style.overflow = 'hidden';
    frame.append(table);
    const width = table.offsetWidth, height = table.offsetHeight;
    let scale = 1, fitted = false, pinch = null;
    function fitScale() {
        return Math.min(1, document.documentElement.clientWidth / width);
    }
    function apply(value, x = innerWidth / 2, y = innerHeight / 2, dx = 0, dy = 0) {
        const next = Math.min(4, Math.max(Math.min(.1, fitScale()), value));
        const ratio = next / scale;
        const left = (scrollX + x - dx) * ratio - x;
        const top = (scrollY + y - dy) * ratio - y;
        scale = next;
        frame.style.width = Math.ceil(width * scale) + 'px';
        frame.style.height = Math.ceil(height * scale) + 'px';
        table.style.transform = 'scale(' + scale + ')';
        scrollTo(fitted ? 0 : left, Math.max(0, top));
        document.title = 'grid:' + scale;
    }
    window.gridZoom = factor => {
        fitted = !factor;
        apply(fitted ? fitScale() : scale * factor, Math.min(innerWidth, width * scale) / 2, innerHeight / 2);
    };
    window.addEventListener('resize', () => { if (fitted) apply(fitScale()); });
    function points(touches) {
        const [a,b] = touches;
        return {x:(a.clientX+b.clientX)/2, y:(a.clientY+b.clientY)/2,
            distance:Math.max(1, Math.hypot(a.clientX-b.clientX,a.clientY-b.clientY))};
    }
    document.addEventListener('touchstart', e => {
        if (e.touches.length !== 2) return;
        e.preventDefault();
        pinch = points(e.touches);
    }, {passive:false});
    document.addEventListener('touchmove', e => {
        if (!pinch || e.touches.length !== 2) return;
        e.preventDefault();
        const p = points(e.touches);
        fitted = false;
        apply(scale * p.distance / pinch.distance, p.x, p.y, p.x-pinch.x, p.y-pinch.y);
        pinch = p;
    }, {passive:false});
    for (const event of ['touchend','touchcancel']) document.addEventListener(event, () => pinch = null);
    apply(1);
})();
