/*
 * K2SO Watcher - dashboard network map (Devices tab).
 *
 * Holds the data (from the page, then /api/network/map every minute), the toolbar
 * state and the grouping of devices into clusters; the drawing is done by one of two
 * renderers registered on K2Devices.renderers: constellation (devices-orbit.js) or
 * topology (devices-topology.js).
 */
(function () {
    'use strict';

    const {el} = window.K2Map;
    const POLL_MS = 60000;
    const CLUSTER_ABOVE = 6;   // a parent with more children than this gets clusters
    const CLUSTER_MIN = 3;     // a category needs this many members to collapse

    const TYPE_ICON = {
        ROUTER: 'router', ACCESS_POINT: 'ap', SWITCH: 'switch', SERVER: 'server', NAS: 'disk', MINER: 'server',
        COMPUTER: 'laptop', LAPTOP: 'laptop', SMARTPHONE: 'phone', TABLET: 'tablet', SMART_TV: 'tv',
        STREAMING_DEVICE: 'tv', SMART_DISPLAY: 'tv', SMART_SPEAKER: 'speaker', PRINTER: 'printer',
        CAMERA: 'camera', SMART_PLUG: 'plug', SMART_SWITCH: 'plug', TEMPERATURE_SENSOR: 'sensor',
        SMART_HOME: 'home', DOOR_LOCK: 'lock', APPLIANCE: 'appliance', GARAGE_DOOR: 'garage',
        EV_CHARGER: 'bolt', GAMING_CONSOLE: 'gamepad', UNKNOWN: 'unknown',
    };

    const CATEGORIES = {
        phones: {label: 'Phones & tablets', icon: 'phone', types: ['SMARTPHONE', 'TABLET']},
        computers: {label: 'Computers', icon: 'laptop', types: ['COMPUTER', 'LAPTOP', 'GAMING_CONSOLE']},
        media: {label: 'TV & media', icon: 'tv', types: ['SMART_TV', 'STREAMING_DEVICE', 'SMART_DISPLAY', 'SMART_SPEAKER']},
        printers: {label: 'Printers', icon: 'printer', types: ['PRINTER']},
        smart: {label: 'Smart home', icon: 'home', types: ['SMART_PLUG', 'SMART_SWITCH', 'TEMPERATURE_SENSOR', 'SMART_HOME', 'DOOR_LOCK']},
        cameras: {label: 'Cameras', icon: 'camera', types: ['CAMERA']},
        appliances: {label: 'Appliances', icon: 'appliance', types: ['APPLIANCE', 'GARAGE_DOOR', 'EV_CHARGER']},
        servers: {label: 'Servers', icon: 'server', types: ['SERVER', 'NAS', 'MINER']},
        unknown: {label: 'Unknown', icon: 'unknown', types: ['UNKNOWN']},
        stale: {label: 'Not seen lately', icon: 'ghost', types: []},
    };
    const CAT_ORDER = Object.keys(CATEGORIES);

    function categoryOf(n) {
        if (n.stale) return 'stale';
        if (!n.known || n.type === 'UNKNOWN') return 'unknown';
        return CAT_ORDER.find(k => CATEGORIES[k].types.includes(n.type)) || 'smart';
    }

    function iconFor(n) {
        return TYPE_ICON[n.type] || 'unknown';
    }

    function isHubRole(n) {
        return n.role === 'ACCESS_POINT' || n.role === 'SWITCH' || n.role === 'ROUTER';
    }

    function vlanClass(vlan, data) {
        const i = data.vlans.findIndex(v => v.name === vlan);
        return i < 0 ? 'vlan-none' : 'vlan-' + Math.min(i, 3);
    }

    function majorityVlan(members) {
        const counts = new Map();
        members.forEach(n => counts.set(n.vlan, (counts.get(n.vlan) || 0) + 1));
        return [...counts.entries()].sort((a, b) => b[1] - a[1])[0][0];
    }

    function ipNum(ip) {
        return ip ? ip.split('.').reduce((a, b) => a * 256 + Number(b), 0) : 1e12;
    }

    /* ---------- Index: parents, children, hubs ---------- */

    function index(data) {
        const byId = new Map(data.nodes.map(n => [n.id, n]));
        const children = new Map();
        data.nodes.forEach(n => {
            if (n.parentId == null || !byId.has(n.parentId)) return;
            if (!children.has(n.parentId)) children.set(n.parentId, []);
            children.get(n.parentId).push(n);
        });
        children.forEach(list => list.sort((a, b) =>
            CAT_ORDER.indexOf(categoryOf(a)) - CAT_ORDER.indexOf(categoryOf(b))
            || (b.online - a.online) || ipNum(a.ip) - ipNum(b.ip)));
        const root = data.nodes.find(n => n.role === 'ROUTER' && n.parentId == null)
            || data.nodes.find(n => n.parentId == null);
        const isHub = n => n !== root && (isHubRole(n) || children.has(n.id));
        return {byId, children, root, isHub};
    }

    /** Devices under a parent that are not hubs themselves, as single nodes and clusters. */
    function groupLeaves(parentId, leaves, state, clusterAbove) {
        const visible = leaves.filter(n => state.showOffline || n.online);
        const limit = clusterAbove == null ? CLUSTER_ABOVE : clusterAbove;
        if (visible.length <= limit) return visible.map(n => ({kind: 'node', node: n}));
        const byCat = new Map();
        visible.forEach(n => {
            const c = categoryOf(n);
            if (!byCat.has(c)) byCat.set(c, []);
            byCat.get(c).push(n);
        });
        const items = [];
        byCat.forEach((members, cat) => {
            const key = parentId + ':' + cat;
            let pool = members;
            if (cat === 'unknown') { // unknown devices online now are never hidden
                pool.filter(n => n.online).forEach(n => items.push({kind: 'node', node: n}));
                pool = pool.filter(n => !n.online);
            }
            const min = limit < CLUSTER_ABOVE ? 2 : CLUSTER_MIN;
            const collapsible = cat !== 'servers' && (pool.length >= min || (cat === 'stale' && pool.length > 1));
            if (collapsible && !state.expanded.has(key) && !state.found.has(key)) {
                items.push({kind: 'cluster', key, cat, members: pool});
                return;
            }
            if (collapsible) items.push({kind: 'collapse', key, cat, members: pool});
            pool.forEach(n => items.push({kind: 'node', node: n, group: collapsible ? key : null}));
        });
        return items;
    }

    function matches(n, q) {
        return [n.name, n.ip || '', n.mac, n.vendor || '', n.typeLabel].join(' ').toLowerCase().includes(q);
    }

    /* ---------- Tooltip ---------- */

    let tip;
    function showTip(target, n, data) {
        if (!tip) {
            tip = el('div', 'nm-tip');
            tip.setAttribute('role', 'tooltip');
            document.body.appendChild(tip);
        }
        tip.replaceChildren();
        const head = el('div', 'nm-tip-h');
        head.append(el('b', null, n.name), el('span', 'nm-tip-st ' + (n.online ? 'on' : 'off'), n.online ? 'online' : 'offline'));
        const vlan = data.vlans.find(v => v.name === n.vlan);
        const rows = [['Type', n.typeLabel], ['IP', n.ip || '—'], ['MAC', n.mac],
            ['VLAN', vlan ? vlan.id + ' · ' + vlan.name : '—'], ['Link', (n.link || '—').toLowerCase()],
            ['Vendor', n.vendor || '—'], ['Last seen', n.lastSeen ? n.lastSeen.replace('T', ' ') : '—']];
        const dl = el('dl');
        rows.forEach(([k, v]) => dl.append(el('dt', null, k), el('dd', null, v)));
        tip.append(head, dl);
        if (!n.known) tip.append(el('p', 'nm-tip-warn', 'Unknown device: never marked known'));
        if (n.parentInferred) tip.append(el('p', 'nm-tip-note', 'Placed automatically from its VLAN; change it on the device page'));
        const r = target.getBoundingClientRect();
        tip.style.display = 'block';
        const tw = tip.offsetWidth, th = tip.offsetHeight;
        let x = r.right + 12;
        if (x + tw > innerWidth - 8) x = r.left - tw - 12;
        tip.style.left = Math.max(8, x) + 'px';
        tip.style.top = Math.min(innerHeight - th - 8, Math.max(8, r.top + r.height / 2 - th / 2)) + 'px';
    }
    function hideTip() { if (tip) tip.style.display = 'none'; }

    /**
     * Hover and focus wiring shared by both renderers. {@code current} gives the device's
     * latest data (elements outlive polls in the constellation).
     */
    function bindTip(node, current, ctx, onHover) {
        const get = typeof current === 'function' ? current : () => current;
        node.addEventListener('mouseenter', () => { showTip(node, get(), ctx.data); if (onHover) onHover(get(), true); });
        node.addEventListener('mouseleave', () => { hideTip(); if (onHover) onHover(get(), false); });
        node.addEventListener('focus', () => showTip(node, get(), ctx.data));
        node.addEventListener('blur', hideTip);
    }

    /* ---------- Controller ---------- */

    function DevicesMap(stage, data) {
        this.stage = stage;
        // expanded: clusters opened by hand; found: clusters opened by the search (cleared with it)
        this.state = {expanded: new Set(), found: new Set(), showOffline: true, hiddenVlans: new Set(), q: ''};
        this.dirty = false;
        this.renderer = null;
        this.setData(data);
    }

    DevicesMap.prototype.setData = function (data) {
        this.data = data;
        this.idx = index(data);
        this.json = JSON.stringify(data);
    };

    DevicesMap.prototype.render = function () {
        const layout = window.K2Map.storedLayout('devices');
        if (!this.renderer || this.renderer.layout !== layout) {
            if (this.renderer) this.renderer.destroy();
            this.stage.dataset.layout = layout;
            this.renderer = new window.K2Devices.renderers[layout](this.stage, this);
            this.renderer.layout = layout;
        }
        hideTip();
        this.dirty = false;
        this.renderer.render();
        this.renderMeta();
    };

    DevicesMap.prototype.refresh = function () {
        if (this.renderer) this.renderer.render();
    };

    /** Dims what the VLAN toggles and the search leave out. */
    DevicesMap.prototype.isDimmed = function (n) {
        if (n.vlan && this.state.hiddenVlans.has(n.vlan) && n !== this.idx.root) return true;
        const q = this.state.q;
        return q !== '' && !matches(n, q);
    };

    DevicesMap.prototype.clusterDimmed = function (members) {
        return members.every(n => this.isDimmed(n));
    };

    DevicesMap.prototype.renderMeta = function () {
        const meta = document.getElementById('devices-meta');
        if (!meta) return;
        const s = this.data.summary;
        meta.replaceChildren(el('b', null, String(s.online)), ' of ', el('b', null, String(s.total)), ' devices online');
        const unk = document.getElementById('devices-unknown');
        if (unk) {
            unk.hidden = s.unknownOnline === 0;
            unk.textContent = s.unknownOnline + ' unknown online';
        }
    };

    DevicesMap.prototype.flashUnknown = function () {
        this.stage.querySelectorAll('.is-unknown:not(.off)').forEach(n => {
            n.classList.remove('flash');
            void n.offsetWidth;
            n.classList.add('flash');
        });
    };

    DevicesMap.prototype.poll = function () {
        fetch('/api/network/map', {headers: {Accept: 'application/json'}})
            .then(r => (r.ok ? r.json() : null))
            .then(data => {
                if (!data || JSON.stringify(data) === this.json) return;
                this.setData(data);
                this.renderVlanChips();
                if (document.getElementById('panel-devices').hidden) this.dirty = true;
                else this.render();
            })
            .catch(() => { /* keep the last map; next poll retries */ });
    };

    DevicesMap.prototype.renderVlanChips = function () {
        const box = document.getElementById('devices-vlans');
        if (!box) return;
        box.replaceChildren();
        this.data.vlans.forEach(v => {
            const b = el('button', 'dash-chip ' + vlanClass(v.name, this.data));
            b.type = 'button';
            b.setAttribute('aria-pressed', String(!this.state.hiddenVlans.has(v.name)));
            b.append(el('i'), 'VLAN ' + v.id + ' · ' + v.name);
            b.title = v.cidr;
            b.addEventListener('click', () => {
                if (this.state.hiddenVlans.has(v.name)) this.state.hiddenVlans.delete(v.name);
                else this.state.hiddenVlans.add(v.name);
                b.setAttribute('aria-pressed', String(!this.state.hiddenVlans.has(v.name)));
                this.refresh();
            });
            box.appendChild(b);
        });
    };

    DevicesMap.prototype.initToolbar = function () {
        this.renderVlanChips();
        const offline = document.getElementById('devices-offline');
        if (offline) offline.addEventListener('click', () => {
            this.state.showOffline = !this.state.showOffline;
            offline.setAttribute('aria-pressed', String(this.state.showOffline));
            this.refresh();
        });
        const expand = document.getElementById('devices-expand');
        if (expand) expand.addEventListener('click', () => {
            const expandAll = this.state.expanded.size === 0;
            this.state.expanded.clear();
            if (expandAll) {
                this.data.nodes.forEach(n => this.state.expanded.add(n.parentId + ':' + categoryOf(n)));
            }
            expand.textContent = expandAll ? 'Collapse all' : 'Expand all';
            this.refresh();
        });
        const unk = document.getElementById('devices-unknown');
        if (unk) unk.addEventListener('click', () => this.flashUnknown());
        const find = document.getElementById('device-find');
        if (find) {
            find.addEventListener('input', () => {
                this.state.q = find.value.trim().toLowerCase();
                this.state.found = new Set(this.state.q.length > 1 // open the clusters holding a match
                    ? this.data.nodes.filter(n => matches(n, this.state.q)).map(n => n.parentId + ':' + categoryOf(n))
                    : []);
                this.refresh();
            });
            document.addEventListener('keydown', e => {
                const typing = /^(INPUT|TEXTAREA|SELECT)$/.test(document.activeElement.tagName);
                if (!document.body.classList.contains('view-devices')) return;
                if (e.key === '/' && !typing) {
                    e.preventDefault();
                    find.focus();
                } else if (e.key === 'Escape' && document.activeElement === find) {
                    find.value = '';
                    this.state.q = '';
                    this.state.found = new Set();
                    this.refresh();
                    find.blur();
                }
            });
        }
    };

    function init() {
        const stage = document.getElementById('devices-map');
        if (!stage) return;
        let data;
        try {
            data = JSON.parse(stage.dataset.map);
        } catch (e) {
            stage.textContent = 'The network map could not be loaded. Reload the page to try again.';
            return;
        }
        const map = new DevicesMap(stage, data);
        const panel = document.getElementById('panel-devices');
        let lastSize = '';
        const renderIfVisible = force => {
            const size = stage.clientWidth + 'x' + stage.clientHeight;
            if (panel.hidden || (!force && size === lastSize)) return;
            lastSize = size;
            map.render();
        };
        map.initToolbar();
        renderIfVisible(true);
        document.addEventListener('view:shown', e => { if (e.detail === 'devices') renderIfVisible(map.dirty); });
        document.addEventListener('layout:change', e => { if (e.detail.view === 'devices') renderIfVisible(true); });
        let resizeTimer;
        window.addEventListener('resize', () => {
            clearTimeout(resizeTimer);
            resizeTimer = setTimeout(() => renderIfVisible(false), 150);
        });
        setInterval(() => map.poll(), POLL_MS);
    }

    window.K2Devices = {
        renderers: {}, CATEGORIES, categoryOf, iconFor, vlanClass, majorityVlan, groupLeaves, bindTip, hideTip,
    };
    document.addEventListener('DOMContentLoaded', init);
})();
