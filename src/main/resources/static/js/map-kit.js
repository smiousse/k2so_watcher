/*
 * K2SO Watcher - shared helpers for the dashboard maps (services and devices).
 *
 * DOM helpers, device icons, the Constellation / Topology layout switch, and
 * zoom-to-fit for the constellation stages. Everything from the server is inserted
 * with textContent / setAttribute, never as HTML.
 */
(function () {
    'use strict';

    const SVG_NS = 'http://www.w3.org/2000/svg';
    const LAYOUTS = ['constellation', 'topology'];
    const FIT_PADDING = 16;

    function el(tag, className, text) {
        const node = document.createElement(tag);
        if (className) node.className = className;
        if (text != null) node.textContent = text;
        return node;
    }

    function svgEl(tag, attrs) {
        const node = document.createElementNS(SVG_NS, tag);
        Object.entries(attrs || {}).forEach(([k, v]) => node.setAttribute(k, v));
        return node;
    }

    const ICON_PATHS = {
        router: 'M3 14h18v6H3z M7 14V9 M17 14V9 M7 17h.01 M11 17h.01',
        ap: 'M5 12.5a10 10 0 0 1 14 0 M8.5 16a5 5 0 0 1 7 0 M12 19.5h.01 M2 9a15 15 0 0 1 20 0',
        switch: 'M2 8h20v8H2z M6 12h.01 M10 12h.01 M14 12h.01 M18 12h.01',
        server: 'M4 4h16v6H4z M4 14h16v6H4z M8 7h.01 M8 17h.01',
        laptop: 'M5 5h14v10H5z M2 19h20',
        phone: 'M8 2h8a1 1 0 0 1 1 1v18a1 1 0 0 1-1 1H8a1 1 0 0 1-1-1V3a1 1 0 0 1 1-1z M11 18h2',
        tablet: 'M6 2h12v20H6z M11 18h2',
        tv: 'M3 6h18v12H3z M8 21h8',
        printer: 'M6 9V3h12v6 M4 9h16v8H4z M7 14h10v7H7z',
        speaker: 'M8 3h8v18H8z M12 16.5a2.5 2.5 0 1 0 0-5a2.5 2.5 0 1 0 0 5 M12 7h.01',
        camera: 'M3 7h12v10H3z M15 10l6-3v10l-6-3',
        plug: 'M9 2v6 M15 2v6 M6 8h12v4a6 6 0 0 1-12 0z M12 18v4',
        sensor: 'M14 14.76V4a2 2 0 0 0-4 0v10.76a4 4 0 1 0 4 0z',
        appliance: 'M5 2h14v20H5z M12 17a4 4 0 1 0 0-8a4 4 0 1 0 0 8 M8 5h.01 M11 5h.01',
        garage: 'M3 21V9l9-6 9 6v12 M7 21v-8h10v8 M7 16h10',
        bolt: 'M13 2L4 14h7l-1 8 9-12h-7z',
        gamepad: 'M6 8h12a4 4 0 0 1 4 4v2a3 3 0 0 1-5.2 2L15 14H9l-1.8 2A3 3 0 0 1 2 14v-2a4 4 0 0 1 4-4z M7 11v2 M6 12h2 M16 12h.01 M18 11h.01',
        home: 'M3 11l9-7 9 7 M5 10v10h14V10 M10 20v-5h4v5',
        lock: 'M6 11h12v10H6z M8 11V7a4 4 0 0 1 8 0v4',
        disk: 'M3 6h18v12H3z M7 14h.01 M11 14h6',
        globe: 'M12 21a9 9 0 1 0 0-18a9 9 0 1 0 0 18 M3 12h18 M12 3c2.5 2.6 3.8 5.6 3.8 9s-1.3 6.4-3.8 9c-2.5-2.6-3.8-5.6-3.8-9S9.5 5.6 12 3z',
        shield: 'M12 2l8 4v6c0 5-3.5 9-8 10-4.5-1-8-5-8-10V6z M9 12l2 2 4-4',
        unknown: 'M9 9a3 3 0 1 1 4 2.8c-.6.3-1 .9-1 1.6V15 M12 19h.01',
        ghost: 'M12 3a7 7 0 0 0-7 7v11l2.5-2 2.5 2 2-2 2 2 2.5-2 2.5 2V10a7 7 0 0 0-7-7z M9.5 10h.01 M14.5 10h.01',
    };

    function iconSvg(name) {
        const svg = svgEl('svg', {viewBox: '0 0 24 24', 'aria-hidden': 'true', class: 'mk-icon'});
        svg.appendChild(svgEl('path', {d: ICON_PATHS[name] || ICON_PATHS.unknown}));
        return svg;
    }

    /* ---------- Layout switch (one per dashboard view, remembered per browser) ---------- */

    function storedLayout(view) {
        try {
            const value = localStorage.getItem('k2so.layout.' + view);
            return LAYOUTS.includes(value) ? value : 'constellation';
        } catch (e) {
            return 'constellation';
        }
    }

    function storeLayout(view, layout) {
        try { localStorage.setItem('k2so.layout.' + view, layout); } catch (e) { /* private mode */ }
    }

    /**
     * Wires the Constellation / Topology buttons. The buttons act on the visible view;
     * each view keeps its own choice. Fires "layout:change" with {view, layout}.
     */
    function initLayoutSwitch() {
        const buttons = Array.from(document.querySelectorAll('.dash-layout [data-layout]'));
        if (!buttons.length) return;
        const current = () => (document.body.classList.contains('view-devices') ? 'devices' : 'services');
        const paint = () => {
            const layout = storedLayout(current());
            buttons.forEach(b => b.setAttribute('aria-pressed', String(b.dataset.layout === layout)));
        };
        buttons.forEach(b => b.addEventListener('click', () => {
            const view = current();
            storeLayout(view, b.dataset.layout);
            paint();
            document.dispatchEvent(new CustomEvent('layout:change', {detail: {view, layout: b.dataset.layout}}));
        }));
        document.addEventListener('view:shown', paint);
        paint();
    }

    /* ---------- Zoom to fit ---------- */

    function translation(node) {
        const t = getComputedStyle(node).transform;
        if (!t || t === 'none') return {x: 0, y: 0};
        const m = new DOMMatrixReadOnly(t);
        return {x: m.m41, y: m.m42};
    }

    /**
     * Box of a node centred on its anchor (left/top, translate(-50%, -50%)) together with
     * its caption. Uses layout sizes, so running animations (scale, opacity) do not matter.
     */
    function nodeBox(node, x, y) {
        const w = node.offsetWidth, h = node.offsetHeight;
        const box = {x1: x - w / 2, y1: y - h / 2, x2: x + w / 2, y2: y + h / 2};
        node.querySelectorAll(':scope > .svc-cap, :scope > .cap').forEach(cap => {
            const t = translation(cap);
            const left = x - w / 2 + cap.offsetLeft + t.x;
            const top = y - h / 2 + cap.offsetTop + t.y;
            box.x1 = Math.min(box.x1, left);
            box.y1 = Math.min(box.y1, top);
            box.x2 = Math.max(box.x2, left + cap.offsetWidth);
            box.y2 = Math.max(box.y2, top + cap.offsetHeight);
        });
        return box;
    }

    /**
     * Scales and centres the layer so every node fits the stage. Leaves it untouched when
     * everything already fits. {@code anchors} is a list of [element, x, y] in layer pixels.
     * {@code reserve} keeps room at the bottom of the stage (legend).
     */
    function fitToStage(stage, layer, anchors, reserve) {
        const width = stage.clientWidth, height = stage.clientHeight - (reserve || 0);
        if (!anchors.length || width <= 0 || height <= 0) return 1;
        const b = {x1: Infinity, y1: Infinity, x2: -Infinity, y2: -Infinity};
        anchors.forEach(([node, x, y]) => {
            const box = nodeBox(node, x, y);
            b.x1 = Math.min(b.x1, box.x1); b.y1 = Math.min(b.y1, box.y1);
            b.x2 = Math.max(b.x2, box.x2); b.y2 = Math.max(b.y2, box.y2);
        });
        const p = FIT_PADDING;
        if (b.x1 >= p && b.y1 >= p && b.x2 <= width - p && b.y2 <= height - p) {
            layer.style.transform = '';
            return 1;
        }
        const bw = b.x2 - b.x1, bh = b.y2 - b.y1;
        const scale = Math.min(1, (width - 2 * p) / bw, (height - 2 * p) / bh);
        const tx = (width - bw * scale) / 2 - b.x1 * scale;
        const ty = (height - bh * scale) / 2 - b.y1 * scale;
        layer.style.transform = 'translate(' + tx.toFixed(1) + 'px,' + ty.toFixed(1) + 'px) scale(' + scale.toFixed(4) + ')';
        return scale;
    }

    /**
     * Circuit-board trace: horizontal, rounded turn at {@code mx}, vertical, horizontal.
     * Drawn left to right: expects x1 < mx < x2.
     */
    function circuit(x1, y1, x2, y2, mx) {
        const rad = Math.min(10, Math.abs(y2 - y1) / 2);
        if (rad < 1) return 'M' + x1 + ',' + y1 + ' H' + x2;
        const s = y2 > y1 ? 1 : -1;
        return 'M' + x1 + ',' + y1 + ' H' + (mx - rad) + ' Q' + mx + ',' + y1 + ' ' + mx + ',' + (y1 + s * rad)
            + ' V' + (y2 - s * rad) + ' Q' + mx + ',' + y2 + ' ' + (mx + rad) + ',' + y2 + ' H' + x2;
    }

    /** Box of an element relative to another one's top-left corner. */
    function relBox(node, origin) {
        const r = node.getBoundingClientRect(), o = origin.getBoundingClientRect();
        return {l: r.left - o.left, r: r.right - o.left, t: r.top - o.top, b: r.bottom - o.top,
            cy: r.top - o.top + r.height / 2};
    }

    /**
     * Makes a constellation stage fill the screen below its top edge, so that zoom-to-fit
     * keeps every node on screen. {@code null} gives the stage back to the stylesheet.
     */
    function sizeStage(stage, fill) {
        if (!fill) {
            stage.style.height = '';
            return;
        }
        const top = stage.getBoundingClientRect().top + window.scrollY;
        stage.style.height = Math.max(360, window.innerHeight - top - 12) + 'px';
    }

    window.K2Map = {el, svgEl, iconSvg, storedLayout, initLayoutSwitch, fitToStage, circuit, relBox, sizeStage};
})();
