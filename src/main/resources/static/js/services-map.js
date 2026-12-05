/*
 * K2SO Watcher - dashboard services map.
 *
 * Draws the homelab as a constellation: a core node, one node per host around it,
 * and each host's services fanned out around the host. Clicking a service opens
 * its local URL in a new tab; the green globe badge opens its public URL.
 * Live status is polled from /api/services/status.
 *
 * All text from the server is inserted with textContent / setAttribute, never as HTML.
 */
(function () {
    'use strict';

    const LIST_BREAKPOINT = 900;
    const STATUS_POLL_MS = 30000;
    const reducedMotion = window.matchMedia('(prefers-reduced-motion: reduce)').matches;

    /* ---------- Tabs (Services is the default, #devices opens Devices) ---------- */

    function initTabs() {
        const tabs = Array.from(document.querySelectorAll('.dash-switch [role="tab"]'));
        if (!tabs.length) return;

        function show(view, focus) {
            tabs.forEach(tab => {
                const selected = tab.dataset.view === view;
                tab.setAttribute('aria-selected', String(selected));
                tab.tabIndex = selected ? 0 : -1;
                document.getElementById(tab.getAttribute('aria-controls')).hidden = !selected;
                if (selected && focus) tab.focus();
            });
            document.body.classList.toggle('view-devices', view === 'devices');
            document.dispatchEvent(new CustomEvent('view:shown', {detail: view}));
        }

        tabs.forEach((tab, i) => {
            tab.addEventListener('click', () => {
                show(tab.dataset.view, false);
                history.replaceState(null, '', tab.dataset.view === 'devices' ? '#devices' : location.pathname);
            });
            tab.addEventListener('keydown', e => {
                if (e.key !== 'ArrowRight' && e.key !== 'ArrowLeft') return;
                const next = tabs[(i + (e.key === 'ArrowRight' ? 1 : tabs.length - 1)) % tabs.length];
                next.click();
                next.focus();
            });
        });
        show(location.hash === '#devices' ? 'devices' : 'services', false);
    }

    /* ---------- Small DOM helpers ---------- */

    const {el, svgEl} = window.K2Map;

    function icon(url) {
        const img = new Image();
        img.alt = '';
        img.decoding = 'async';
        img.src = url;
        if (/\.(png|ico|webp)$/i.test(url)) img.className = 'tile';
        return img;
    }

    function globe() {
        const svg = svgEl('svg', {viewBox: '0 0 24 24', fill: 'none', stroke: 'currentColor',
            'stroke-width': '2', 'stroke-linecap': 'round', 'aria-hidden': 'true'});
        svg.appendChild(svgEl('circle', {cx: '12', cy: '12', r: '9'}));
        svg.appendChild(svgEl('path', {d: 'M3 12h18M12 3c2.5 2.6 3.8 5.6 3.8 9s-1.3 6.4-3.8 9c-2.5-2.6-3.8-5.6-3.8-9S9.5 5.6 12 3z'}));
        return svg;
    }

    function shortUrl(url) {
        return url.replace(/^https?:\/\//, '').replace(/\/$/, '');
    }

    function externalLink(className, href, label) {
        const a = el('a', className);
        a.href = href;
        a.target = '_blank';
        a.rel = 'noopener noreferrer';
        a.setAttribute('aria-label', label);
        return a;
    }

    function publicBadge(svc) {
        const a = externalLink('svc-ext', svc.publicUrl,
            'Open ' + svc.name + ' from the internet (' + shortUrl(svc.publicUrl) + ') in a new tab');
        a.title = 'Also on the internet: ' + shortUrl(svc.publicUrl);
        a.appendChild(globe());
        return a;
    }

    /* ---------- Layout ---------- */

    // Biggest host on the left, the others spread over the right-hand side.
    function hostAngles(hosts) {
        const order = hosts.map((h, i) => i).sort((a, b) => hosts[b].services.length - hosts[a].services.length);
        const angles = new Array(hosts.length);
        if (hosts.length === 1) {
            angles[order[0]] = Math.PI;
            return angles;
        }
        if (hosts.length > 6) {
            order.forEach((hostIndex, k) => { angles[hostIndex] = Math.PI + (2 * Math.PI * k) / hosts.length; });
            return angles;
        }
        angles[order[0]] = Math.PI;
        const rest = order.slice(1);
        const spread = Math.min(Math.PI * 0.9, Math.PI * 0.22 * rest.length);
        rest.forEach((hostIndex, k) => {
            angles[hostIndex] = rest.length === 1 ? 0 : -spread / 2 + (spread * k) / (rest.length - 1);
        });
        return angles;
    }

    function geometry(stage, hosts) {
        // at least 1200 x 640, then zoomed out to fit: small screens get a smaller map, not a squashed one
        const width = Math.max(stage.clientWidth, 1200);
        const height = Math.max(stage.clientHeight - 40, 640);
        const leftHeavy = hosts.length > 1 && hosts.length <= 6;
        return {
            width, height,
            core: {x: width * (leftHeavy ? 0.54 : 0.5), y: height * 0.48},
            rx: Math.min(width * 0.24, 420),
            ry: Math.min(height * 0.3, 230),
            reach: Math.min(height * 0.4, width * 0.17, 280),
        };
    }

    function servicePositions(host, hostPos, outward, g) {
        const n = host.services.length;
        const spread = Math.min(Math.PI * 1.2, n * 0.45);
        const twoRings = n > 12;
        // no clamping to the stage: the whole drawing is zoomed out to fit instead
        return host.services.map((svc, i) => {
            // A lone service bends toward the horizontal, where the stage has the most room.
            const angle = n === 1 ? outward - 0.55 * Math.sin(outward) : outward - spread / 2 + (spread * i) / (n - 1);
            const radius = g.reach * (n === 1 ? 0.8 : twoRings && i % 2 ? 0.72 : 1);
            return {x: hostPos.x + Math.cos(angle) * radius, y: hostPos.y + Math.sin(angle) * radius};
        });
    }

    function curve(a, b, bend) {
        const mx = (a.x + b.x) / 2, my = (a.y + b.y) / 2, dx = b.x - a.x, dy = b.y - a.y;
        return 'M' + a.x + ',' + a.y + ' Q' + (mx - dy * bend) + ',' + (my + dx * bend) + ' ' + b.x + ',' + b.y;
    }

    /* ---------- Map ---------- */

    function ServicesMap(stage, data) {
        this.stage = stage;
        this.data = data;
        this.layer = stage.querySelector('.svc-zoom');
        this.svg = stage.querySelector('.svc-links');
        this.nodes = [];
        this.links = [];
        this.serviceNodes = new Map();
        this.statuses = new Map();
        data.hosts.forEach(h => h.services.forEach(s => this.statuses.set(String(s.id), s.status)));
    }

    ServicesMap.prototype.render = function () {
        this.clear();
        const layout = window.K2Map.storedLayout('services');
        this.stage.dataset.layout = layout;
        this.stage.classList.remove('as-list');
        window.K2Map.sizeStage(this.stage, layout !== 'topology' && this.stage.clientWidth >= LIST_BREAKPOINT);
        if (layout === 'topology') {
            window.K2Services.renderTopology(this);
        } else if (this.stage.clientWidth < LIST_BREAKPOINT) {
            this.renderList();
        } else {
            this.renderMap();
            this.fit();
        }
        this.applyStatuses();
        this.applyFilter();
    };

    ServicesMap.prototype.clear = function () {
        this.nodes.forEach(n => n.remove());
        this.nodes = [];
        this.links = [];
        this.serviceNodes.clear();
        while (this.svg.firstChild) this.svg.firstChild.remove();
        this.stage.querySelectorAll('.svc-list, .topo').forEach(n => n.remove());
        if (this.onTopologyClear) this.onTopologyClear();
        this.layer.style.transform = '';
    };

    /** Zooms the constellation out when it does not fit the stage (legend kept clear). */
    ServicesMap.prototype.fit = function () {
        const anchors = this.nodes.map(n => [n, parseFloat(n.style.left), parseFloat(n.style.top)]);
        const legend = this.stage.querySelector('.svc-legend');
        window.K2Map.fitToStage(this.stage, this.layer, anchors, legend ? legend.offsetHeight + 12 : 0);
    };

    ServicesMap.prototype.place = function (node, pos, delay) {
        node.style.left = pos.x + 'px';
        node.style.top = pos.y + 'px';
        node.style.setProperty('--d', delay + 's');
        this.layer.appendChild(node);
        this.nodes.push(node);
    };

    ServicesMap.prototype.link = function (a, b, opts) {
        const path = svgEl('path', {d: curve(a, b, opts.trunk ? 0 : 0.12), class: 'svc-link' + (opts.trunk ? ' trunk' : '')});
        this.svg.appendChild(path);
        path.style.setProperty('--len', path.getTotalLength());
        path.style.setProperty('--d', opts.delay + 's');
        path.dataset.host = opts.hostId;
        if (opts.serviceId != null) path.dataset.service = opts.serviceId;
        this.links.push(path);
        return path;
    };

    ServicesMap.prototype.pulse = function (path, seconds) {
        if (reducedMotion) return;
        const dot = svgEl('circle', {r: '2.5', cx: '-99', class: 'svc-pulse'});
        dot.appendChild(svgEl('animateMotion', {dur: seconds + 's', begin: '1.6s', repeatCount: 'indefinite',
            path: path.getAttribute('d')}));
        this.svg.appendChild(dot);
    };

    ServicesMap.prototype.renderMap = function () {
        const g = geometry(this.stage, this.data.hosts);
        const angles = hostAngles(this.data.hosts);
        this.place(coreNode(), g.core, 0);

        this.data.hosts.forEach((host, hi) => {
            const a = angles[hi];
            const hostPos = {x: g.core.x + Math.cos(a) * g.rx, y: g.core.y + Math.sin(a) * g.ry};
            this.pulse(this.link(g.core, hostPos, {trunk: true, delay: 0.15, hostId: host.id}), 4 + hi);
            this.place(hostNode(host), hostPos, 0.6);

            const outward = Math.atan2(hostPos.y - g.core.y, (hostPos.x - g.core.x) * g.ry / g.rx || 1);
            servicePositions(host, hostPos, outward, g).forEach((pos, i) => {
                const svc = host.services[i];
                this.link(hostPos, pos, {delay: 0.9 + i * 0.05, hostId: host.id, serviceId: svc.id});
                const node = serviceNode(svc, host);
                node.addEventListener('mouseenter', () => this.trace(svc.id, host.id));
                node.addEventListener('mouseleave', () => this.trace(null));
                node.addEventListener('focusin', () => this.trace(svc.id, host.id));
                node.addEventListener('focusout', () => this.trace(null));
                this.place(node, pos, 1.2 + i * 0.05);
                this.serviceNodes.set(String(svc.id), node);
            });
        });
    };

    ServicesMap.prototype.renderList = function () {
        this.stage.classList.add('as-list');
        const list = el('ul', 'svc-list');
        this.data.hosts.forEach(host => {
            const group = el('li');
            const title = el('h2');
            title.append(icon(host.iconUrl), el('span', null, host.name), el('small', null, host.ip));
            const items = el('ul');
            host.services.forEach(svc => {
                const row = el('li', 'svc-row');
                row.dataset.search = searchText(svc, host);
                const main = externalLink('main', svc.url, 'Open ' + svc.name + ' (' + shortUrl(svc.url) + ') in a new tab');
                main.append(el('span', null, svc.name), el('small', null, shortUrl(svc.url)));
                row.append(icon(svc.iconUrl), main);
                if (svc.publicUrl) row.appendChild(publicBadge(svc));
                items.appendChild(row);
                this.serviceNodes.set(String(svc.id), row);
            });
            group.append(title, items);
            list.appendChild(group);
        });
        this.stage.insertBefore(list, this.stage.querySelector('.svc-legend'));
    };

    ServicesMap.prototype.trace = function (serviceId, hostId) {
        this.links.forEach(path => {
            const onPath = serviceId != null && (path.dataset.service === String(serviceId)
                || (path.classList.contains('trunk') && path.dataset.host === String(hostId)));
            path.classList.toggle('hot', onPath);
        });
    };

    /* ---------- Status ---------- */

    ServicesMap.prototype.updateStatuses = function (statuses) {
        Object.entries(statuses).forEach(([id, status]) => this.statuses.set(id, status));
        this.applyStatuses();
    };

    ServicesMap.prototype.applyStatuses = function () {
        let down = 0;
        this.serviceNodes.forEach((node, id) => {
            const status = this.statuses.get(id) || 'UNKNOWN';
            node.classList.toggle('up', status === 'UP');
            node.classList.toggle('down', status === 'DOWN');
            if (status === 'DOWN') down++;
        });
        this.links.forEach(path => {
            if (path.dataset.service) path.classList.toggle('down', this.statuses.get(path.dataset.service) === 'DOWN');
        });
        this.nodes.filter(n => n.classList.contains('svc-host')).forEach(node => {
            const host = this.data.hosts.find(h => String(h.id) === node.dataset.host);
            const allDown = host.services.length > 0
                && host.services.every(s => this.statuses.get(String(s.id)) === 'DOWN');
            node.classList.toggle('down', allDown);
        });
        const label = document.getElementById('services-down');
        if (label) {
            label.hidden = down === 0;
            label.textContent = down === 1 ? '1 not responding' : down + ' not responding';
        }
    };

    /* ---------- Filter ---------- */

    ServicesMap.prototype.setFilter = function (query) {
        this.query = query.trim().toLowerCase();
        this.applyFilter();
    };

    ServicesMap.prototype.applyFilter = function () {
        const q = this.query || '';
        this.serviceNodes.forEach(node => {
            node.classList.toggle('dim', q !== '' && !node.dataset.search.includes(q));
            if (node.classList.contains('svc-row')) node.hidden = q !== '' && !node.dataset.search.includes(q);
        });
        this.stage.querySelectorAll('.svc-list > li').forEach(group => {
            group.hidden = !group.querySelector('.svc-row:not([hidden])');
        });
    };

    /* ---------- Nodes ---------- */

    function searchText(svc, host) {
        return [svc.name, svc.url, svc.publicUrl || '', host.name, host.ip].join(' ').toLowerCase();
    }

    function coreNode() {
        const node = el('div', 'svc-node svc-core');
        const disc = el('span', 'svc-disc');
        const brand = el('strong', null, 'K2');
        brand.appendChild(el('span', null, 'SO'));
        disc.appendChild(brand);
        const cap = el('span', 'svc-cap');
        cap.appendChild(el('span', 'lbl', 'Homelab'));
        node.append(disc, cap);
        return node;
    }

    function hostNode(host) {
        const node = el('div', 'svc-node svc-host kind-' + host.kind);
        node.dataset.host = host.id;
        const disc = el('span', 'svc-disc');
        disc.appendChild(icon(host.iconUrl));
        const cap = el('span', 'svc-cap');
        cap.append(el('span', 'lbl', host.name), el('span', 'addr', host.ip));
        node.append(disc, cap);
        return node;
    }

    function serviceNode(svc, host) {
        const node = el('div', 'svc-node svc-service');
        node.dataset.search = searchText(svc, host);
        const disc = el('span', 'svc-disc');
        disc.append(icon(svc.iconUrl), el('span', 'svc-status'));
        const hit = externalLink('hit', svc.url,
            'Open ' + svc.name + ' on the local network (' + shortUrl(svc.url) + ') in a new tab');
        const cap = el('span', 'svc-cap');
        cap.append(el('span', 'lbl', svc.name), el('span', 'addr', shortUrl(svc.url)));
        if (svc.publicUrl) cap.appendChild(el('span', 'pub', shortUrl(svc.publicUrl)));
        node.append(disc, hit, cap);
        if (svc.publicUrl) node.appendChild(publicBadge(svc));
        return node;
    }

    /* ---------- Wiring ---------- */

    function pollStatus(map) {
        fetch('/api/services/status', {headers: {Accept: 'application/json'}})
            .then(r => (r.ok ? r.json() : null))
            .then(body => { if (body && body.statuses) map.updateStatuses(body.statuses); })
            .catch(() => { /* keep last known status; next poll retries */ });
    }

    function initFind(map) {
        const input = document.getElementById('service-find');
        if (!input) return;
        input.addEventListener('input', () => map.setFilter(input.value));
        document.addEventListener('keydown', e => {
            const typing = /^(INPUT|TEXTAREA|SELECT)$/.test(document.activeElement.tagName);
            if (e.key === '/' && !typing && !document.body.classList.contains('view-devices')) {
                e.preventDefault();
                input.focus();
            } else if (e.key === 'Escape' && document.activeElement === input) {
                input.value = '';
                map.setFilter('');
                input.blur();
            }
        });
    }

    window.K2Services = {icon, globe, externalLink, publicBadge, shortUrl, searchText};

    function init() {
        initTabs();
        window.K2Map.initLayoutSwitch();
        const stage = document.getElementById('services-map');
        if (!stage) return;

        let data;
        try {
            data = JSON.parse(stage.dataset.map);
        } catch (e) {
            stage.textContent = 'The services map could not be loaded. Reload the page to try again.';
            return;
        }

        const map = new ServicesMap(stage, data);
        const panel = document.getElementById('panel-services');
        let lastSize = '';
        const renderIfVisible = force => {
            const size = stage.clientWidth + 'x' + window.innerHeight;
            if (panel.hidden || (!force && size === lastSize)) return;
            lastSize = size;
            map.render();
        };
        renderIfVisible(true);
        document.addEventListener('view:shown', e => { if (e.detail === 'services') renderIfVisible(false); });
        document.addEventListener('layout:change', e => { if (e.detail.view === 'services') renderIfVisible(true); });
        let resizeTimer;
        window.addEventListener('resize', () => {
            clearTimeout(resizeTimer);
            resizeTimer = setTimeout(() => renderIfVisible(false), 150);
        });

        initFind(map);
        setInterval(() => pollStatus(map), STATUS_POLL_MS);
        setTimeout(() => pollStatus(map), 6000); // first background check lands ~5s after startup
    }

    document.addEventListener('DOMContentLoaded', init);
})();
