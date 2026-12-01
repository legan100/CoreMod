// bluemap/web/assets/claim_ui.js
(() => {
    let selectMode = false;

    // Zonen vom Server: [{ id, name, dimension, players: [], boxes: [{ minX, minZ, maxX, maxZ }], outerSegments: [], blockCount }]
    let serverZones = [];

    // Aktuell ausgewählte Zone
    let selectedZone = null;

    // Aktives Werkzeug im Dock: null | 'append' | 'cut'
    let activeZoneTool = null;

    // Gezogene oder eingegebene Änderung, die auf Bestätigung wartet
    let pendingModification = null;

    // Freie Zieh-/Koordinaten-Auswahl für neue Zonen [{ minX, minZ, maxX, maxZ }]
    let freeSelectionRects = [];

    // Feste Koordinaten des Zieh-Ursprungs (in Block-Koordinaten)
    let dragAnchorWorld = null;
    let dragAnchorBlock = null;
    let isMouseDown = false;
    let dragStartClient = { x: 0, y: 0 };
    let hasDragged = false;

    // Cache für UUID -> Spielername
    const uuidNameCache = new Map();

    // 1. CSS FÜR PANEL, DOCK & MARQUEE INJIZIEREN
    const extraStyle = document.createElement('style');
    extraStyle.textContent = `
        .claim-btn-row {
            display: flex;
            gap: 4px;
            margin-bottom: 6px;
        }
        .claim-btn-row button {
            flex: 1;
            padding: 6px 0;
            border: none;
            border-radius: 2px;
            cursor: pointer;
            font-weight: 600;
            font-size: 0.85em;
        }
        .claim-options-row {
            display: flex;
            align-items: center;
            justify-content: space-between;
            gap: 6px;
            margin-bottom: 8px;
            font-size: 0.8em;
            color: #ccc;
        }
        .claim-options-row label {
            display: flex;
            align-items: center;
            gap: 4px;
            cursor: pointer;
            user-select: none;
        }
        .claim-dim-select {
            background: #141923;
            border: 1px solid #334455;
            color: #fff;
            border-radius: 3px;
            padding: 3px 6px;
            font-size: 0.95em;
        }
        .coord-grid {
            display: grid;
            grid-template-columns: 1fr 1fr;
            gap: 4px;
            margin-bottom: 6px;
        }
        .coord-grid input {
            width: 100%;
            box-sizing: border-box;
            background: #0d1219;
            border: 1px solid #334455;
            color: #fff;
            padding: 4px 6px;
            border-radius: 3px;
            font-size: 0.82em;
            font-family: monospace;
        }
        .coord-grid input:focus {
            outline: none;
            border-color: #3498db;
        }
        .rect-chip {
            display: flex;
            justify-content: space-between;
            align-items: center;
            gap: 6px;
            padding: 2px 4px;
            border-radius: 2px;
            background: #1b222d;
            margin-bottom: 2px;
            font-size: 11px;
        }
        .rect-chip button {
            background: transparent;
            border: none;
            color: #ff7675;
            cursor: pointer;
            font-weight: bold;
            padding: 0 4px;
        }

        /* --- MARQUEE-AUSWAHLRECHTECK --- */
        #claim-marquee-box {
            position: fixed;
            pointer-events: none;
            z-index: 1000000;
            display: none;
            box-sizing: border-box;
            border: 2px dashed #2ecc71;
            background-color: rgba(46, 204, 113, 0.28);
            box-shadow: 0 0 14px rgba(46, 204, 113, 0.4);
        }
        #claim-marquee-box.cut-mode {
            border: 2px dashed #e74c3c;
            background-color: rgba(231, 76, 60, 0.28);
            box-shadow: 0 0 14px rgba(231, 76, 60, 0.4);
        }
        #claim-marquee-box.new-mode {
            border: 2px dashed #3498db;
            background-color: rgba(52, 152, 219, 0.28);
            box-shadow: 0 0 14px rgba(52, 152, 219, 0.4);
        }
        #claim-marquee-badge {
            position: absolute;
            bottom: 6px;
            right: 6px;
            background: rgba(15, 20, 28, 0.95);
            color: #fff;
            padding: 4px 8px;
            border-radius: 4px;
            font-size: 11px;
            font-weight: bold;
            font-family: inherit;
            border: 1px solid rgba(255, 255, 255, 0.25);
            white-space: nowrap;
            box-shadow: 0 2px 8px rgba(0,0,0,0.6);
        }

        /* --- STATUS- & LADE-OVERLAY --- */
        #claim-feedback-toast {
            position: fixed;
            top: 25px;
            left: 50%;
            transform: translateX(-50%);
            background: rgba(18, 22, 28, 0.96);
            color: #fff;
            border: 2px solid #3498db;
            border-radius: 6px;
            padding: 12px 24px;
            font-size: 0.95em;
            font-weight: 500;
            z-index: 9999999;
            box-shadow: 0 10px 30px rgba(0,0,0,0.8);
            display: none;
            align-items: center;
            gap: 12px;
            font-family: inherit;
            pointer-events: none;
        }
        #claim-feedback-toast.success { border-color: #2ecc71; color: #2ecc71; }
        #claim-feedback-toast.error { border-color: #e74c3c; color: #ff6b6b; }
        #claim-feedback-toast.loading { border-color: #f39c12; color: #f1c40f; }

        .claim-spinner {
            width: 18px;
            height: 18px;
            border: 3px solid rgba(255,255,255,0.2);
            border-top-color: currentColor;
            border-radius: 50%;
            animation: claim-spin 0.8s linear infinite;
        }
        @keyframes claim-spin { to { transform: rotate(360deg); } }

        /* --- DOCK FÜR DIE AKTIV GEWÄHLTE ZONE --- */
        #active-zone-dock {
            margin-top: 10px;
            background: #151d28;
            border: 2px solid #f39c12;
            border-radius: 6px;
            padding: 10px;
            display: none;
        }
        .dock-header {
            display: flex;
            justify-content: space-between;
            align-items: center;
            margin-bottom: 6px;
            border-bottom: 1px solid #334455;
            padding-bottom: 4px;
        }
        .dock-header b {
            color: #f39c12;
            font-size: 0.95em;
        }
        .dock-close-btn {
            background: transparent;
            border: none;
            color: #888;
            font-size: 1.3em;
            cursor: pointer;
            line-height: 1;
        }
        .dock-close-btn:hover { color: #fff; }

        .dock-name-row {
            display: flex;
            gap: 4px;
            margin-bottom: 6px;
        }
        .dock-name-input {
            flex-grow: 1;
            box-sizing: border-box;
            background: #0d1219;
            border: 1px solid #334455;
            color: #f39c12;
            font-weight: bold;
            font-size: 0.92em;
            padding: 5px 8px;
            border-radius: 3px;
        }
        .dock-name-input:focus {
            border-color: #f39c12;
            outline: none;
        }
        .dock-name-save {
            background: #f39c12;
            color: #000;
            border: none;
            border-radius: 3px;
            padding: 0 10px;
            font-weight: bold;
            cursor: pointer;
            font-size: 0.85em;
        }
        .dock-name-save:hover { background: #f1c40f; }

        .dock-tools-row {
            display: flex;
            gap: 4px;
            margin-bottom: 6px;
        }
        .dock-tools-row button {
            flex: 1;
            padding: 7px 4px;
            border: 1px solid #334455;
            border-radius: 3px;
            background: #1e2837;
            color: #fff;
            font-size: 0.8em;
            font-weight: 600;
            cursor: pointer;
            transition: all 0.2s;
        }
        .dock-tools-row button.btn-active-tool {
            background: #f39c12 !important;
            color: #000 !important;
            border-color: #f39c12 !important;
        }

        .dock-boxes-list {
            max-height: 95px;
            overflow-y: auto;
            background: #0d1219;
            border: 1px solid #263244;
            border-radius: 3px;
            padding: 4px;
            margin-bottom: 8px;
            font-family: monospace;
        }

        .dock-player-list {
            display: flex;
            flex-direction: column;
            gap: 5px;
            max-height: 140px;
            overflow-y: auto;
            margin-bottom: 8px;
        }
        .dock-player-row {
            display: flex;
            align-items: center;
            background: #1e2837;
            border: 1px solid #2d3b4e;
            border-radius: 3px;
            padding: 4px 6px;
            gap: 8px;
        }
        .dock-player-head {
            width: 22px;
            height: 22px;
            border-radius: 2px;
            image-rendering: pixelated;
        }
        .dock-player-name {
            flex-grow: 1;
            font-size: 0.88em;
            font-weight: 600;
            overflow: hidden;
            text-overflow: ellipsis;
            white-space: nowrap;
        }
        .dock-btn-remove {
            background: #c62828;
            color: #fff;
            border: none;
            border-radius: 2px;
            padding: 3px 6px;
            font-size: 0.75em;
            font-weight: 600;
            cursor: pointer;
        }
        .dock-btn-remove:hover { background: #e53935; }

        .dock-add-row {
            display: flex;
            gap: 4px;
            margin-bottom: 8px;
        }
        .dock-add-row input {
            flex-grow: 1;
            background: #0d1219;
            border: 1px solid #334455;
            color: #fff;
            padding: 5px 8px;
            border-radius: 2px;
            font-size: 0.85em;
        }
        .dock-add-row button {
            background: #2e7d32;
            color: #fff;
            border: none;
            border-radius: 2px;
            padding: 5px 10px;
            font-weight: 600;
            font-size: 0.85em;
            cursor: pointer;
        }
        .dock-add-row button:hover { background: #388e3c; }

        .dock-hint {
            font-size: 0.78em;
            color: #8fa1b8;
            line-height: 1.3em;
            background: #0d1219;
            padding: 6px;
            border-radius: 3px;
        }

        #pending-commit-box {
            display: none;
            background: #111a24;
            border: 2px solid #2ecc71;
            border-radius: 5px;
            padding: 8px;
            margin-top: 8px;
            margin-bottom: 8px;
        }
        #pending-commit-box.is-cut {
            border-color: #e74c3c;
        }
        .btn-commit {
            background: #27ae60;
            color: #fff;
            width: 100%;
            padding: 8px;
            font-size: 0.9em;
            font-weight: bold;
            border: none;
            border-radius: 3px;
            cursor: pointer;
            margin-top: 6px;
        }
        .btn-commit:hover { background: #2ecc71; }
        .btn-commit-cancel {
            background: #444;
            color: #fff;
            width: 100%;
            padding: 5px;
            font-size: 0.8em;
            border: none;
            border-radius: 3px;
            cursor: pointer;
            margin-top: 4px;
        }
        .btn-commit-cancel:hover { background: #555; }

        .dock-overlap-row {
            display: none;
            background: #1a2332;
            border: 1px dashed #3498db;
            border-radius: 4px;
            padding: 6px;
            margin-bottom: 8px;
            font-size: 0.8em;
        }
    `;
    document.head.appendChild(extraStyle);

    // Marquee Element im DOM anlegen
    const marqueeBox = document.createElement('div');
    marqueeBox.id = 'claim-marquee-box';
    const marqueeBadge = document.createElement('div');
    marqueeBadge.id = 'claim-marquee-badge';
    marqueeBadge.textContent = '0 Blöcke';
    marqueeBox.appendChild(marqueeBadge);
    document.body.appendChild(marqueeBox);

    // Toast Feedback Element im DOM anlegen
    const feedbackToast = document.createElement('div');
    feedbackToast.id = 'claim-feedback-toast';
    feedbackToast.innerHTML = `<div class="claim-spinner" id="toast-spinner"></div><span id="toast-text">Bereit</span>`;
    document.body.appendChild(feedbackToast);

    const toastSpinner = document.getElementById('toast-spinner');
    const toastText = document.getElementById('toast-text');
    let toastTimeout = null;

    function showFeedback(text, type = 'loading', duration = 0) {
        if (toastTimeout) clearTimeout(toastTimeout);
        feedbackToast.className = type;
        feedbackToast.style.display = 'flex';
        toastSpinner.style.display = type === 'loading' ? 'block' : 'none';
        toastText.innerHTML = text;

        if (duration > 0) {
            toastTimeout = setTimeout(() => {
                feedbackToast.style.display = 'none';
            }, duration);
        }
    }

    const savedApiKey = sessionStorage.getItem('coremod_claim_key') || '';

    // 2. HAUPT-PANEL AUFBAUEN
    const panel = document.createElement('div');
    panel.id = 'claim-panel';
    panel.innerHTML = `
        <h3>Bauzonen</h3>
        <button id="toggle-select-mode" class="claim-toggle-btn">Auswahl-Modus: AUS</button>

        <div class="claim-options-row">
            <label title="Beim Ziehen auf ganze Chunks (16×16 Blöcke) einrasten">
                <input type="checkbox" id="claim-chunk-snap" />
                Chunk-Raster (16×16)
            </label>
            <select id="claim-dimension" class="claim-dim-select" title="Dimension der Bauzonen">
                <option value="minecraft:overworld">Overworld</option>
                <option value="minecraft:the_nether">Nether</option>
                <option value="minecraft:the_end">End</option>
            </select>
        </div>

        <div style="font-size: 0.8em; color: var(--theme-fg-light,#aaa); margin-bottom: 0.5em; line-height: 1.3em;">
            • <b>Klick auf Zone:</b> Auswählen &amp; bearbeiten<br>
            • <b>Ziehen / Koordinaten:</b> Mehrere Rechtecke = 1 Zone
        </div>

        <!-- DOCK FÜR DIE AKTIV GEWÄHLTE ZONE -->
        <div id="active-zone-dock">
            <div class="dock-header">
                <b>📍 Aktive Zone</b>
                <button class="dock-close-btn" id="dock-btn-close" title="Abwählen">&times;</button>
            </div>

            <label style="font-size: 0.72em; color: #aaa; text-transform: uppercase; font-weight: bold;">Zonen-Name:</label>
            <div class="dock-name-row">
                <input type="text" id="dock-zone-name" class="dock-name-input" placeholder="Zonen-Name..." autocomplete="off" />
                <button id="dock-btn-rename" class="dock-name-save" title="Name speichern">💾</button>
            </div>

            <div style="font-size: 0.78em; color: #aaa; margin-bottom: 6px;" id="dock-coords-text">
                0 Blöcke
            </div>

            <div class="dock-overlap-row" id="dock-overlap-container">
                <span id="dock-overlap-label">Überlappt mit:</span>
                <div id="dock-overlap-buttons" style="display: flex; gap: 4px; flex-wrap: wrap; margin-top: 4px;"></div>
            </div>

            <div style="font-size: 0.8em; font-weight: 600; color: #ddd; margin-bottom: 3px;">Teilbereiche (Rechtecke):</div>
            <div class="dock-boxes-list" id="dock-boxes-list"></div>

            <div style="font-size: 0.8em; font-weight: 600; color: #ddd; margin-bottom: 4px;">Gebiet anpassen (ziehen oder Koordinaten):</div>
            <div class="dock-tools-row">
                <button id="btn-dock-append" title="Klicken und auf Karte ziehen">+ Gebiet anhängen</button>
                <button id="btn-dock-cut" title="Klicken und auf Karte ziehen">- Bereich abtrennen</button>
            </div>

            <div class="coord-grid">
                <input type="number" id="dock-from-x" placeholder="Von X" />
                <input type="number" id="dock-from-z" placeholder="Von Z" />
                <input type="number" id="dock-to-x" placeholder="Bis X" />
                <input type="number" id="dock-to-z" placeholder="Bis Z" />
            </div>
            <div class="claim-btn-row">
                <button id="btn-dock-coord-append" style="background:#2e7d32;color:#fff;">+ Von/Bis anhängen</button>
                <button id="btn-dock-coord-cut" style="background:#c62828;color:#fff;">- Von/Bis abtrennen</button>
            </div>

            <div id="pending-commit-box">
                <div style="font-size: 0.85em; font-weight: bold;" id="pending-box-title">Markierter Bereich:</div>
                <div style="font-size: 0.8em; color: #bbb; margin-top: 2px;" id="pending-box-desc">0 Blöcke</div>
                <button class="btn-commit" id="btn-apply-pending">✅ Änderungen jetzt anwenden</button>
                <button class="btn-commit-cancel" id="btn-cancel-pending">❌ Auswahl verwerfen</button>
            </div>

            <div style="font-size: 0.82em; font-weight: 600; color: #ddd; margin-bottom: 4px;">Berechtigte Spieler:</div>
            <div class="dock-player-list" id="dock-players">
                <div style="color: #888; font-size: 0.8em;">Keine Spieler</div>
            </div>

            <div class="dock-add-row">
                <input type="text" id="dock-new-player" placeholder="Spieler hinzufügen..." autocomplete="off" />
                <button id="dock-btn-add">+ Hinzufügen</button>
            </div>

            <div class="dock-hint" id="dock-instructions">
                Klicke auf <b>+ Gebiet anhängen</b> oder <b>- Bereich abtrennen</b>, ziehe den Rahmen und bestätige — oder gib Von/Bis-Koordinaten direkt ein.
            </div>

            <div style="margin-top: 8px;">
                <button id="dock-btn-delete-zone" style="background: #8e0000; color: #fff; border: none; border-radius: 2px; padding: 5px; font-size: 0.8em; font-weight: 600; cursor: pointer; width: 100%;">❌ Gesamte Bauzone löschen</button>
            </div>
        </div>

        <!-- BEREICH FÜR NEUE ZONEN -->
        <div id="new-zone-controls">
            <div style="font-size: 0.85em; font-weight: 500; margin-top: 4px; margin-bottom: 4px;">Neue Zone erstellen:</div>
            <input type="text" id="claim-new-name" class="claim-input" placeholder="Zonen-Name (z.B. Hauptstrecke)" autocomplete="off" />

            <div class="coord-grid">
                <input type="number" id="new-from-x" placeholder="Von X" />
                <input type="number" id="new-from-z" placeholder="Von Z" />
                <input type="number" id="new-to-x" placeholder="Bis X" />
                <input type="number" id="new-to-z" placeholder="Bis Z" />
            </div>
            <div class="claim-btn-row">
                <button id="btn-new-add-coord" style="background:#2c3e50;color:#fff;">+ Rechteck aus Koordinaten</button>
            </div>

            <div id="chunk-list" class="claim-chunk-box">Keine Bereiche gewählt</div>

            <input type="text" id="claim-player" class="claim-input" placeholder="Erster Spieler (optional, Name/UUID)" autocomplete="off" />

            <div class="claim-btn-row">
                <button id="btn-claim-create" class="btn-add" title="Neue Zone mit allen markierten Rechtecken erstellen">+ Neue Zone erstellen</button>
                <button id="btn-claim-clear" class="btn-clear" title="Auswahl aufheben">Reset</button>
            </div>
        </div>

        <input type="password" id="claim-key" class="claim-input" style="margin-top: 8px;" placeholder="Admin API-Key eingeben" value="${savedApiKey}" autocomplete="off" />

        <div class="claim-btn-row">
            <button id="btn-claim-reload" style="background-color: #1976d2; color: #fff;" title="Zonen von Server neu laden">🔄 Zonen laden</button>
        </div>
        <div id="claim-status"></div>
    `;
    document.body.appendChild(panel);

    const toggleBtn = document.getElementById('toggle-select-mode');
    const chunkSnapCheckbox = document.getElementById('claim-chunk-snap');
    const dimSelect = document.getElementById('claim-dimension');

    const activeZoneDock = document.getElementById('active-zone-dock');
    const dockZoneName = document.getElementById('dock-zone-name');
    const dockBtnRename = document.getElementById('dock-btn-rename');
    const dockCoordsText = document.getElementById('dock-coords-text');
    const dockBoxesList = document.getElementById('dock-boxes-list');
    const dockPlayers = document.getElementById('dock-players');
    const dockNewPlayer = document.getElementById('dock-new-player');
    const dockBtnAdd = document.getElementById('dock-btn-add');
    const dockBtnClose = document.getElementById('dock-btn-close');
    const dockBtnDeleteZone = document.getElementById('dock-btn-delete-zone');
    const btnDockAppend = document.getElementById('btn-dock-append');
    const btnDockCut = document.getElementById('btn-dock-cut');
    const dockInstructions = document.getElementById('dock-instructions');
    const dockOverlapContainer = document.getElementById('dock-overlap-container');
    const dockOverlapButtons = document.getElementById('dock-overlap-buttons');

    const dockFromX = document.getElementById('dock-from-x');
    const dockFromZ = document.getElementById('dock-from-z');
    const dockToX = document.getElementById('dock-to-x');
    const dockToZ = document.getElementById('dock-to-z');

    const pendingCommitBox = document.getElementById('pending-commit-box');
    const pendingBoxTitle = document.getElementById('pending-box-title');
    const pendingBoxDesc = document.getElementById('pending-box-desc');
    const btnApplyPending = document.getElementById('btn-apply-pending');
    const btnCancelPending = document.getElementById('btn-cancel-pending');

    const newZoneControls = document.getElementById('new-zone-controls');
    const claimNewName = document.getElementById('claim-new-name');
    const newFromX = document.getElementById('new-from-x');
    const newFromZ = document.getElementById('new-from-z');
    const newToX = document.getElementById('new-to-x');
    const newToZ = document.getElementById('new-to-z');
    const chunkList = document.getElementById('chunk-list');
    const playerInput = document.getElementById('claim-player');
    const keyInput = document.getElementById('claim-key');

    keyInput.addEventListener('input', () => {
        const val = keyInput.value.trim();
        sessionStorage.setItem('coremod_claim_key', val);
        if (val.length >= 8) {
            loadExistingClaims(false);
        }
    });

    // Tastatur-Fix: BlueMap-Hotkeys (W, A, S, D, ...) in Inputfeldern stoppen
    panel.querySelectorAll('input, select').forEach(el => {
        ['keydown', 'keyup', 'keypress'].forEach(evt => {
            el.addEventListener(evt, e => e.stopPropagation());
        });
    });
    panel.addEventListener('wheel', e => e.stopPropagation());

    dimSelect.addEventListener('change', () => {
        selectedZone = null;
        setZoneTool(null);
        cancelPendingModification();
        updateDockUI();
        renderAllMarkers();
    });

    function getBlueMap() {
        return window.bluemap
            || document.getElementById('app')?.__vue_app__?.config?.globalProperties?.$bluemap;
    }

    function getApiUrl() {
        const hostIp = window.location.hostname || '142.132.197.239';
        return `http://${hostIp}:8767/buildzone`;
    }

    function currentDimension() {
        return dimSelect.value || 'minecraft:overworld';
    }

    function boxFromPoints(x1, z1, x2, z2, snapToChunks = false) {
        let minX = Math.min(x1, x2);
        let maxX = Math.max(x1, x2);
        let minZ = Math.min(z1, z2);
        let maxZ = Math.max(z1, z2);
        if (snapToChunks) {
            minX = Math.floor(minX / 16) * 16;
            maxX = Math.floor(maxX / 16) * 16 + 15;
            minZ = Math.floor(minZ / 16) * 16;
            maxZ = Math.floor(maxZ / 16) * 16 + 15;
        }
        return { minX, minZ, maxX, maxZ };
    }

    function boxBlockCount(box) {
        return (box.maxX - box.minX + 1) * (box.maxZ - box.minZ + 1);
    }

    function toApiBox(box) {
        return {
            from: { x: box.minX, z: box.minZ },
            to: { x: box.maxX, z: box.maxZ }
        };
    }

    function protectOurMarkerSet() {
        const bm = getBlueMap();
        if (!bm?.mapViewer?.markers) return;

        const root = bm.mapViewer.markers;
        if (!root.__claimsProtected) {
            root.__claimsProtected = true;
            const origUpdate = root.updateMarkerSetsFromData.bind(root);
            root.updateMarkerSetsFromData = function(e, preserveList = []) {
                const list = Array.isArray(preserveList) ? [...preserveList] : [];
                if (!list.includes('coremod-claims')) list.push('coremod-claims');
                return origUpdate(e, list);
            };
        }
    }

    toggleBtn.addEventListener('click', () => {
        selectMode = !selectMode;
        toggleBtn.textContent = selectMode ? 'Auswahl-Modus: AN' : 'Auswahl-Modus: AUS';
        toggleBtn.classList.toggle('active', selectMode);
    });

    dockBtnClose.addEventListener('click', () => {
        selectedZone = null;
        setZoneTool(null);
        cancelPendingModification();
        updateDockUI();
        renderAllMarkers();
    });

    document.getElementById('btn-claim-clear').addEventListener('click', () => {
        freeSelectionRects = [];
        updateSelectionList();
        renderAllMarkers();
    });

    document.getElementById('btn-claim-reload').addEventListener('click', () => {
        loadExistingClaims(true);
    });

    // 3. WERKZEUG-MODUS (ANHÄNGEN / ABTRENNEN)
    function setZoneTool(tool) {
        activeZoneTool = tool;
        btnDockAppend.classList.toggle('btn-active-tool', tool === 'append');
        btnDockCut.classList.toggle('btn-active-tool', tool === 'cut');

        if (tool === 'append') {
            dockInstructions.innerHTML = `🟢 <b>Gebiet anhängen aktiv:</b> Ziehe auf der Karte mit der linken Maustaste ein Rechteck auf.`;
            showFeedback('Ziehe das neue Gebiet auf der Karte auf...', 'loading', 3000);
        } else if (tool === 'cut') {
            dockInstructions.innerHTML = `🔴 <b>Bereich abtrennen aktiv:</b> Ziehe auf der Karte über den Bereich, der abgetrennt werden soll.`;
            showFeedback('Ziehe den Bereich auf, der abgetrennt werden soll...', 'loading', 3000);
        } else {
            dockInstructions.innerHTML = `Klicke auf <b>+ Gebiet anhängen</b> oder <b>- Bereich abtrennen</b>, ziehe den Rahmen und bestätige — oder gib Von/Bis-Koordinaten direkt ein.`;
        }
    }

    btnDockAppend.addEventListener('click', () => {
        setZoneTool(activeZoneTool === 'append' ? null : 'append');
    });

    btnDockCut.addEventListener('click', () => {
        setZoneTool(activeZoneTool === 'cut' ? null : 'cut');
    });

    function cancelPendingModification() {
        pendingModification = null;
        pendingCommitBox.style.display = 'none';
        renderAllMarkers();
    }
    btnCancelPending.addEventListener('click', cancelPendingModification);

    btnApplyPending.addEventListener('click', async () => {
        if (!pendingModification || !selectedZone) return;

        const mod = pendingModification;
        const box = { minX: mod.minX, minZ: mod.minZ, maxX: mod.maxX, maxZ: mod.maxZ };
        const action = mod.action === 'add' ? 'add_boxes' : 'cut_boxes';
        const statusMsg = mod.action === 'add' ? 'Erweitere Bauzone...' : 'Trenne Bereich ab...';

        cancelPendingModification();
        setZoneTool(null);

        await sendZoneApi({
            action,
            id: selectedZone.id,
            boxes: [toApiBox(box)]
        }, statusMsg);
    });

    // Direkte Koordinaten-Buttons im Dock
    function readCoordBox(fromXEl, fromZEl, toXEl, toZEl) {
        const x1 = parseInt(fromXEl.value, 10);
        const z1 = parseInt(fromZEl.value, 10);
        const x2 = parseInt(toXEl.value, 10);
        const z2 = parseInt(toZEl.value, 10);
        if ([x1, z1, x2, z2].some(Number.isNaN)) {
            throw new Error('Bitte alle vier Koordinaten (Von X/Z, Bis X/Z) eingeben.');
        }
        return boxFromPoints(x1, z1, x2, z2, false);
    }

    document.getElementById('btn-dock-coord-append').addEventListener('click', async () => {
        if (!selectedZone) return;
        try {
            const box = readCoordBox(dockFromX, dockFromZ, dockToX, dockToZ);
            await sendZoneApi({
                action: 'add_boxes',
                id: selectedZone.id,
                boxes: [toApiBox(box)]
            }, 'Erweitere Bauzone...');
        } catch (e) {
            showFeedback(e.message, 'error', 3500);
        }
    });

    document.getElementById('btn-dock-coord-cut').addEventListener('click', async () => {
        if (!selectedZone) return;
        try {
            const box = readCoordBox(dockFromX, dockFromZ, dockToX, dockToZ);
            await sendZoneApi({
                action: 'cut_boxes',
                id: selectedZone.id,
                boxes: [toApiBox(box)]
            }, 'Trenne Bereich ab...');
        } catch (e) {
            showFeedback(e.message, 'error', 3500);
        }
    });

    document.getElementById('btn-new-add-coord').addEventListener('click', () => {
        try {
            const box = readCoordBox(newFromX, newFromZ, newToX, newToZ);
            freeSelectionRects.push(box);
            updateSelectionList();
            renderAllMarkers();
        } catch (e) {
            showFeedback(e.message, 'error', 3500);
        }
    });

    // Umbenennen per Button oder Enter
    async function saveZoneName() {
        if (!selectedZone) return;
        const newName = dockZoneName.value.trim();
        if (!newName || newName === selectedZone.name) return;
        await sendZoneApi({
            action: 'rename',
            id: selectedZone.id,
            name: newName
        }, 'Speichere Zonen-Namen...');
    }

    dockBtnRename.addEventListener('click', saveZoneName);
    dockZoneName.addEventListener('keydown', (e) => {
        if (e.key === 'Enter') {
            e.preventDefault();
            saveZoneName();
        }
    });

    // 4. UUID- UND NAMENSAUFLÖSUNG
    async function resolvePlayerName(uuid) {
        if (!uuid) return 'Unbekannt';
        if (uuidNameCache.has(uuid)) return uuidNameCache.get(uuid);

        const storageKey = 'bm_name_' + uuid;
        const stored = localStorage.getItem(storageKey);
        if (stored) {
            uuidNameCache.set(uuid, stored);
            return stored;
        }

        try {
            const res = await fetch(`https://playerdb.co/api/player/minecraft/${uuid}`);
            const data = await res.json();
            if (data?.data?.player?.username) {
                const name = data.data.player.username;
                uuidNameCache.set(uuid, name);
                localStorage.setItem(storageKey, name);
                return name;
            }
        } catch (e) {}

        return uuid.substring(0, 8) + '...';
    }

    async function resolveUUID(input) {
        const clean = input.trim();
        const uuidRegex = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
        if (uuidRegex.test(clean)) return clean;

        const res = await fetch(`https://playerdb.co/api/player/minecraft/${encodeURIComponent(clean)}`);
        const data = await res.json();
        if (data?.data?.player?.id) {
            const uuid = data.data.player.id;
            const name = data.data.player.username;
            uuidNameCache.set(uuid, name);
            localStorage.setItem('bm_name_' + uuid, name);
            return uuid;
        }
        throw new Error(`Spieler "${clean}" nicht gefunden.`);
    }

    // 5. SCHNELLE O(N²) AUSSENKONTUR FÜR BELIEBIG GROSSE BLOCK-RECHTECKE
    function subtractIntervals(start, end, cuts) {
        let intervals = [[start, end]];
        for (let i = 0; i < cuts.length; i++) {
            const [cs, ce] = cuts[i];
            if (ce <= start || cs >= end) continue;
            const next = [];
            for (let j = 0; j < intervals.length; j++) {
                const [is, ie] = intervals[j];
                if (ce <= is || cs >= ie) {
                    next.push([is, ie]);
                } else {
                    if (is < cs) next.push([is, cs]);
                    if (ce < ie) next.push([ce, ie]);
                }
            }
            intervals = next;
            if (intervals.length === 0) break;
        }
        return intervals;
    }

    function computeCleanPerimeterSegments(boxes) {
        const segments = [];

        for (let i = 0; i < boxes.length; i++) {
            const b = boxes[i];
            const bx1 = b.minX;
            const bx2 = b.maxX + 1;
            const bz1 = b.minZ;
            const bz2 = b.maxZ + 1;

            // Obere Kante (z = minZ): verdeckt durch Boxen, die z = minZ - 1 berühren
            const topCuts = [];
            // Untere Kante (z = maxZ + 1): verdeckt durch Boxen, die z = maxZ + 1 berühren
            const bottomCuts = [];
            // Linke Kante (x = minX): verdeckt durch Boxen, die x = minX - 1 berühren
            const leftCuts = [];
            // Rechte Kante (x = maxX + 1): verdeckt durch Boxen, die x = maxX + 1 berühren
            const rightCuts = [];

            for (let j = 0; j < boxes.length; j++) {
                if (i === j) continue;
                const o = boxes[j];
                if (o.minZ <= b.minZ - 1 && o.maxZ >= b.minZ - 1) topCuts.push([o.minX, o.maxX + 1]);
                if (o.minZ <= b.maxZ + 1 && o.maxZ >= b.maxZ + 1) bottomCuts.push([o.minX, o.maxX + 1]);
                if (o.minX <= b.minX - 1 && o.maxX >= b.minX - 1) leftCuts.push([o.minZ, o.maxZ + 1]);
                if (o.minX <= b.maxX + 1 && o.maxX >= b.maxX + 1) rightCuts.push([o.minZ, o.maxZ + 1]);
            }

            for (const [s, e] of subtractIntervals(bx1, bx2, topCuts)) segments.push([s, bz1, e, bz1]);
            for (const [s, e] of subtractIntervals(bx1, bx2, bottomCuts)) segments.push([s, bz2, e, bz2]);
            for (const [s, e] of subtractIntervals(bz1, bz2, leftCuts)) segments.push([bx1, s, bx1, e]);
            for (const [s, e] of subtractIntervals(bz1, bz2, rightCuts)) segments.push([bx2, s, bx2, e]);
        }

        return segments;
    }

    function parseServerZones(data) {
        if (!Array.isArray(data)) return [];
        return data.map(z => {
            const boxes = Array.isArray(z.boxes) ? z.boxes : [];
            let blockCount = 0;
            for (const b of boxes) blockCount += boxBlockCount(b);

            return {
                id: z.id,
                name: z.name || 'Bauzone',
                dimension: z.dimension || 'minecraft:overworld',
                players: Array.isArray(z.players) ? z.players : [],
                boxes,
                outerSegments: computeCleanPerimeterSegments(boxes),
                blockCount,
                contains: (bx, bz) => {
                    for (let i = 0; i < boxes.length; i++) {
                        const b = boxes[i];
                        if (bx >= b.minX && bx <= b.maxX && bz >= b.minZ && bz <= b.maxZ) return true;
                    }
                    return false;
                }
            };
        });
    }

    function updateSelectionList() {
        let total = 0;
        for (const r of freeSelectionRects) total += boxBlockCount(r);

        if (total === 0) {
            chunkList.textContent = 'Keine Bereiche gewählt';
            return;
        }
        chunkList.innerHTML = `<b>${total.toLocaleString('de-DE')} Blöcke</b> (${freeSelectionRects.length} Rechteck${freeSelectionRects.length > 1 ? 'e' : ''})` +
            freeSelectionRects.map((r, idx) => `
                <div class="rect-chip">
                    <span>X:${r.minX}..${r.maxX} Z:${r.minZ}..${r.maxZ}</span>
                    <button data-remove-rect="${idx}" title="Rechteck entfernen">&times;</button>
                </div>
            `).join('');

        chunkList.querySelectorAll('[data-remove-rect]').forEach(btn => {
            btn.addEventListener('click', () => {
                const idx = parseInt(btn.getAttribute('data-remove-rect'), 10);
                freeSelectionRects.splice(idx, 1);
                updateSelectionList();
                renderAllMarkers();
            });
        });
    }

    // 6. ZONEN-DOCK AKTUALISIEREN
    function selectZone(zone) {
        selectedZone = zone;
        setZoneTool(null);
        cancelPendingModification();
        freeSelectionRects = [];
        updateSelectionList();
        updateDockUI();
        renderAllMarkers();
        showFeedback(`"${zone.name}" ausgewählt`, 'success', 2000);
    }

    function updateDockUI() {
        if (!selectedZone) {
            activeZoneDock.style.display = 'none';
            newZoneControls.style.display = 'block';
            return;
        }

        activeZoneDock.style.display = 'block';
        newZoneControls.style.display = 'none';

        dockZoneName.value = selectedZone.name;
        dockCoordsText.textContent = `${selectedZone.blockCount.toLocaleString('de-DE')} Blöcke in ${selectedZone.boxes.length} Rechteck(en) · ${selectedZone.dimension}`;

        // Überlappungen mit anderen Zonen derselben Dimension prüfen
        const overlappingZones = serverZones.filter(other => {
            if (other.id === selectedZone.id || other.dimension !== selectedZone.dimension) return false;
            for (const b1 of selectedZone.boxes) {
                for (const b2 of other.boxes) {
                    if (Math.max(b1.minX, b2.minX) <= Math.min(b1.maxX, b2.maxX) &&
                        Math.max(b1.minZ, b2.minZ) <= Math.min(b1.maxZ, b2.maxZ)) {
                        return true;
                    }
                }
            }
            return false;
        });

        if (overlappingZones.length > 0) {
            dockOverlapContainer.style.display = 'block';
            dockOverlapButtons.innerHTML = '';
            overlappingZones.forEach(other => {
                const btn = document.createElement('button');
                btn.style.cssText = 'background: #2a3b50; border: 1px solid #3498db; color: #fff; border-radius: 3px; padding: 2px 6px; cursor: pointer; font-size: 0.85em; font-weight: bold;';
                btn.textContent = `🔄 Zu "${other.name}"`;
                btn.onclick = () => selectZone(other);
                dockOverlapButtons.appendChild(btn);
            });
        } else {
            dockOverlapContainer.style.display = 'none';
        }

        // Rechtecke der Zone anzeigen
        dockBoxesList.innerHTML = '';
        selectedZone.boxes.forEach((b, idx) => {
            const chip = document.createElement('div');
            chip.className = 'rect-chip';
            chip.innerHTML = `
                <span>#${idx + 1}: X:${b.minX}..${b.maxX} Z:${b.minZ}..${b.maxZ}</span>
                <button title="Dieses Rechteck abtrennen">&times;</button>
            `;
            chip.querySelector('button').addEventListener('click', async () => {
                await sendZoneApi({
                    action: 'cut_boxes',
                    id: selectedZone.id,
                    boxes: [toApiBox(b)]
                }, 'Entferne Teilbereich...');
            });
            dockBoxesList.appendChild(chip);
        });

        if (!selectedZone.players || selectedZone.players.length === 0) {
            dockPlayers.innerHTML = '<div style="color: #aaa; font-style: italic; font-size: 0.85em;">Keine Spieler zugewiesen (niemand darf bauen).</div>';
            return;
        }

        dockPlayers.innerHTML = '';
        for (const uuid of selectedZone.players) {
            const row = document.createElement('div');
            row.className = 'dock-player-row';
            row.innerHTML = `
                <img class="dock-player-head" src="https://mc-heads.net/avatar/${uuid}/20" alt="Head" />
                <div class="dock-player-name" id="dock-pname-${uuid}">Lade Name...</div>
                <button class="dock-btn-remove" data-uuid="${uuid}" title="Spieler aus Zone entfernen">🗑️</button>
            `;

            row.querySelector('.dock-btn-remove').addEventListener('click', async () => {
                await sendZoneApi({
                    action: 'remove_players',
                    id: selectedZone.id,
                    players: [uuid]
                }, 'Entferne Spieler...');
            });

            dockPlayers.appendChild(row);

            resolvePlayerName(uuid).then(name => {
                const el = document.getElementById(`dock-pname-${uuid}`);
                if (el) el.textContent = name;
            });
        }
    }

    dockBtnAdd.addEventListener('click', async () => {
        if (!selectedZone) return;
        const name = dockNewPlayer.value.trim();
        if (!name) return;

        try {
            showFeedback(`Suche Spieler "${name}"...`, 'loading');
            const uuid = await resolveUUID(name);
            dockNewPlayer.value = '';
            await sendZoneApi({
                action: 'add_players',
                id: selectedZone.id,
                players: [uuid]
            }, `Füge ${name} hinzu...`);
        } catch (e) {
            showFeedback('Fehler: ' + e.message, 'error', 4000);
        }
    });

    dockBtnDeleteZone.addEventListener('click', async () => {
        if (!selectedZone) return;
        if (confirm(`Möchtest du die Bauzone "${selectedZone.name}" wirklich löschen?`)) {
            const id = selectedZone.id;
            selectedZone = null;
            setZoneTool(null);
            cancelPendingModification();
            updateDockUI();
            await sendZoneApi({ action: 'delete', id }, 'Lösche Bauzone...');
        }
    });

    // 7. KOORDINATEN-UMRECHNUNG (WELT <-> SCREEN)
    function worldToScreen(worldX, worldY, worldZ) {
        const bm = getBlueMap();
        if (!bm?.mapViewer?.camera) return null;

        const mv = bm.mapViewer;
        const container = mv.rootElement || document.getElementById('map-container');
        if (!container) return null;
        const rect = container.getBoundingClientRect();

        try {
            mv.camera.updateMatrixWorld();
            const vec = mv.camera.position.clone();
            vec.set(worldX, worldY, worldZ);
            vec.project(mv.camera);

            const screenX = rect.left + ((vec.x + 1) / 2) * rect.width;
            const screenY = rect.top + ((-vec.y + 1) / 2) * rect.height;

            return { x: screenX, y: screenY };
        } catch (e) {
            return null;
        }
    }

    function screenToWorld(clientX, clientY) {
        const bm = getBlueMap();
        if (!bm?.mapViewer) return null;

        const mv = bm.mapViewer;
        const container = mv.rootElement || document.getElementById('map-container');
        if (!container) return null;
        const rect = container.getBoundingClientRect();

        const ndcX = ((clientX - rect.left) / rect.width) * 2 - 1;
        const ndcY = -((clientY - rect.top) / rect.height) * 2 + 1;

        mv.camera.updateMatrixWorld();
        mv.raycaster.setFromCamera({ x: ndcX, y: ndcY }, mv.camera);

        const ray = mv.raycaster.ray;
        const groundY = 64;

        if (ray && Math.abs(ray.direction.y) > 1e-4) {
            const t = (groundY - ray.origin.y) / ray.direction.y;
            return {
                x: ray.origin.x + ray.direction.x * t,
                y: groundY,
                z: ray.origin.z + ray.direction.z * t
            };
        }
        return null;
    }

    // 8. ZONEN VOM SERVER LADEN
    async function loadExistingClaims(manual = false) {
        const key = keyInput.value.trim() || sessionStorage.getItem('coremod_claim_key');
        if (!key) {
            if (manual) showFeedback('Bitte Admin API-Key eingeben!', 'error', 3000);
            return;
        }

        if (manual) showFeedback('Lade Bauzonen von Port 8767...', 'loading');

        const abortCtrl = new AbortController();
        const timeoutId = setTimeout(() => abortCtrl.abort(), 15000);

        try {
            const response = await fetch(getApiUrl(), {
                method: 'GET',
                headers: { 'X-API-Key': key },
                signal: abortCtrl.signal
            });
            clearTimeout(timeoutId);

            if (response.status === 401) throw new Error('Ungültiger API-Key (401 Unauthorized)');
            if (!response.ok) throw new Error(`HTTP ${response.status} (${response.statusText})`);

            const data = await response.json();
            serverZones = parseServerZones(data);

            if (selectedZone) {
                selectedZone = serverZones.find(z => z.id === selectedZone.id) || null;
                updateDockUI();
            }

            renderAllMarkers();

            if (manual) {
                const dimZones = serverZones.filter(z => z.dimension === currentDimension());
                showFeedback(`${dimZones.length} Bauzone(n) geladen (${serverZones.length} gesamt)`, 'success', 2500);
            }
        } catch (e) {
            clearTimeout(timeoutId);
            showFeedback(`Fehler beim Laden: ${e.message}`, 'error', 5000);
            console.warn('Bauzonen-Abruf fehlgeschlagen:', e);
        }
    }

    // 9. 3D-RENDERING: BLOCK-RECHTECKE + NAHTLOSE AUSSENKONTUR
    function renderAllMarkers() {
        const bm = getBlueMap();
        if (!bm?.mapViewer?.markers) return;

        protectOurMarkerSet();

        let set = bm.mapViewer.markers.markerSets.get('coremod-claims');
        if (!set) {
            bm.mapViewer.markers.updateMarkerSetFromData('coremod-claims', {
                label: 'Bauzonen',
                toggleable: true,
                defaultHidden: false,
                sorting: 50,
                markers: {}
            });
            set = bm.mapViewer.markers.markerSets.get('coremod-claims');
        }
        if (!set) return;

        const markersData = {};
        const renderY = (bm.mapViewer.controlsManager && bm.mapViewer.controlsManager.position.y) || 75;
        const dim = currentDimension();

        // A) Gespeicherte Bauzonen der aktiven Dimension
        serverZones.filter(z => z.dimension === dim).forEach((zone) => {
            const isSelected = (selectedZone && selectedZone.id === zone.id);

            zone.boxes.forEach((b, bIdx) => {
                const x1 = b.minX;
                const z1 = b.minZ;
                const x2 = b.maxX + 1;
                const z2 = b.maxZ + 1;

                markersData[`sz_${zone.id}_f${bIdx}`] = {
                    type: 'shape',
                    shape: [
                        { x: x1, z: z1 },
                        { x: x2, z: z1 },
                        { x: x2, z: z2 },
                        { x: x1, z: z2 }
                    ],
                    shapeY: renderY + (isSelected ? 1.0 : 0.5),
                    lineColor: { r: 0, g: 0, b: 0, a: 0.0 },
                    fillColor: isSelected ? { r: 243, g: 156, b: 18, a: 0.45 } : { r: 0, g: 150, b: 255, a: 0.3 },
                    lineWidth: 0,
                    depthTest: false,
                    label: `${zone.name} (${zone.blockCount.toLocaleString('de-DE')} Blöcke)`,
                    detail: `<b>${zone.name}</b> (${zone.boxes.length} Rechtecke · ${zone.blockCount.toLocaleString('de-DE')} Blöcke)<br><small style="color: #64b5f6;">👉 Klicken zum Auswählen & Bearbeiten</small>`,
                    listed: false
                };
            });

            zone.outerSegments.forEach((seg, sIdx) => {
                markersData[`sz_${zone.id}_e${sIdx}`] = {
                    type: 'line',
                    line: [
                        { x: seg[0], y: renderY + (isSelected ? 1.2 : 0.7), z: seg[1] },
                        { x: seg[2], y: renderY + (isSelected ? 1.2 : 0.7), z: seg[3] }
                    ],
                    lineColor: isSelected ? { r: 243, g: 156, b: 18, a: 1.0 } : { r: 30, g: 144, b: 255, a: 0.95 },
                    lineWidth: isSelected ? 3 : 2,
                    depthTest: false,
                    listed: false
                };
            });
        });

        // B) Freie Auswahl für neue Zone (GRÜN)
        freeSelectionRects.forEach((r, idx) => {
            markersData['free_sel_' + idx] = {
                type: 'shape',
                shape: [
                    { x: r.minX, z: r.minZ },
                    { x: r.maxX + 1, z: r.minZ },
                    { x: r.maxX + 1, z: r.maxZ + 1 },
                    { x: r.minX, z: r.maxZ + 1 }
                ],
                shapeY: renderY + 1.5,
                lineColor: { r: 0, g: 230, b: 120, a: 0.95 },
                fillColor: { r: 46, g: 204, b: 113, a: 0.45 },
                lineWidth: 3,
                depthTest: false,
                listed: false
            };
        });

        // C) Bestätigte Auswahl im Dock (Vorschau)
        if (pendingModification) {
            const b = pendingModification;
            const isCut = (b.action === 'remove');

            markersData['pending_preview'] = {
                type: 'shape',
                shape: [
                    { x: b.minX, z: b.minZ },
                    { x: b.maxX + 1, z: b.minZ },
                    { x: b.maxX + 1, z: b.maxZ + 1 },
                    { x: b.minX, z: b.maxZ + 1 }
                ],
                shapeY: renderY + 1.8,
                lineColor: isCut ? { r: 231, g: 76, b: 60, a: 1.0 } : { r: 46, g: 204, b: 113, a: 1.0 },
                fillColor: isCut ? { r: 231, g: 76, b: 60, a: 0.45 } : { r: 46, g: 204, b: 113, a: 0.45 },
                lineWidth: 3,
                depthTest: false,
                listed: false
            };
        }

        set.updateMarkersFromData(markersData);
        bm.mapViewer.redraw();
    }

    // 10. FLÜSSIGES MARQUEE-ZIEHEN (BLOCK- ODER CHUNK-RASTER)
    function updateMarqueeUI(clientX, clientY) {
        if (!dragAnchorWorld) return;

        const startScreen = worldToScreen(dragAnchorWorld.x, 64, dragAnchorWorld.z) || dragStartClient;
        const currScreen = { x: clientX, y: clientY };

        const left = Math.min(startScreen.x, currScreen.x);
        const top = Math.min(startScreen.y, currScreen.y);
        const width = Math.abs(currScreen.x - startScreen.x);
        const height = Math.abs(currScreen.y - startScreen.y);

        marqueeBox.style.display = 'block';
        marqueeBox.style.left = `${left}px`;
        marqueeBox.style.top = `${top}px`;
        marqueeBox.style.width = `${width}px`;
        marqueeBox.style.height = `${height}px`;

        if (activeZoneTool === 'append') {
            marqueeBox.className = '';
        } else if (activeZoneTool === 'cut') {
            marqueeBox.className = 'cut-mode';
        } else {
            marqueeBox.className = 'new-mode';
        }

        const currWorld = screenToWorld(clientX, clientY);
        if (currWorld && dragAnchorBlock) {
            const currBX = Math.floor(currWorld.x);
            const currBZ = Math.floor(currWorld.z);
            const rect = boxFromPoints(dragAnchorBlock.x, dragAnchorBlock.z, currBX, currBZ, chunkSnapCheckbox.checked);
            const cnt = boxBlockCount(rect);

            const label = activeZoneTool === 'append' ? '➕ Anfügen' : (activeZoneTool === 'cut' ? '✂️ Abtrennen' : 'Auswahl');
            marqueeBadge.textContent = `${label}: ${cnt.toLocaleString('de-DE')} Blöcke [X: ${rect.minX}..${rect.maxX}, Z: ${rect.minZ}..${rect.maxZ}]`;
        }
    }

    function registerDragEvents() {
        const mapContainer = document.getElementById('map-container');
        if (!mapContainer) {
            setTimeout(registerDragEvents, 150);
            return;
        }

        mapContainer.addEventListener('mousedown', (e) => {
            if (panel.contains(e.target)) return;

            const isToolActive = !!activeZoneTool;
            if (!selectMode && !isToolActive && !selectedZone) return;

            if (e.button === 0 || e.button === 2) {
                const worldPos = screenToWorld(e.clientX, e.clientY);
                if (!worldPos) return;

                isMouseDown = true;
                hasDragged = false;
                dragStartClient = { x: e.clientX, y: e.clientY };

                dragAnchorWorld = { x: worldPos.x, z: worldPos.z };
                dragAnchorBlock = {
                    x: Math.floor(worldPos.x),
                    z: Math.floor(worldPos.z)
                };

                if (selectMode || isToolActive || selectedZone) {
                    e.preventDefault();
                    e.stopPropagation();
                }
            }
        }, { capture: true });

        window.addEventListener('mousemove', (e) => {
            if (!isMouseDown || !dragAnchorWorld) return;

            const dx = Math.abs(e.clientX - dragStartClient.x);
            const dy = Math.abs(e.clientY - dragStartClient.y);

            if (dx > 4 || dy > 4 || hasDragged) {
                hasDragged = true;
                const isToolActive = !!activeZoneTool;
                if (selectMode || isToolActive) {
                    updateMarqueeUI(e.clientX, e.clientY);
                    e.preventDefault();
                    e.stopPropagation();
                }
            }
        }, { capture: true });

        window.addEventListener('wheel', () => {
            if (isMouseDown && dragAnchorWorld && (selectMode || activeZoneTool)) {
                requestAnimationFrame(() => {
                    updateMarqueeUI(dragStartClient.x, dragStartClient.y);
                });
            }
        }, { passive: true });

        window.addEventListener('mouseup', async (e) => {
            if (!isMouseDown) return;
            isMouseDown = false;
            marqueeBox.style.display = 'none';

            const p1 = dragAnchorBlock;
            const p2 = screenToWorld(e.clientX, e.clientY);
            const dim = currentDimension();

            // A) Klick auf Zone: Auswählen
            if (!hasDragged && p1 && e.button === 0 && !activeZoneTool) {
                const clickedZones = serverZones.filter(z => z.dimension === dim && z.contains(p1.x, p1.z));
                if (clickedZones.length > 0) {
                    let nextZone = clickedZones[0];
                    if (selectedZone && clickedZones.length > 1) {
                        const curIdx = clickedZones.findIndex(z => z.id === selectedZone.id);
                        if (curIdx !== -1) {
                            nextZone = clickedZones[(curIdx + 1) % clickedZones.length];
                        }
                    }
                    selectZone(nextZone);
                    dragAnchorWorld = null;
                    dragAnchorBlock = null;
                    return;
                } else if (!selectMode) {
                    selectedZone = null;
                    setZoneTool(null);
                    cancelPendingModification();
                    updateDockUI();
                    renderAllMarkers();
                    dragAnchorWorld = null;
                    dragAnchorBlock = null;
                    return;
                }
            }

            // B) Ziehen bei aktivem Werkzeug (+ Anfügen / - Abtrennen)
            if (selectedZone && activeZoneTool && hasDragged && p1 && p2) {
                e.preventDefault();
                e.stopPropagation();

                const rect = boxFromPoints(p1.x, p1.z, Math.floor(p2.x), Math.floor(p2.z), chunkSnapCheckbox.checked);
                const count = boxBlockCount(rect);

                pendingModification = {
                    action: activeZoneTool === 'append' ? 'add' : 'remove',
                    ...rect,
                    count
                };

                pendingCommitBox.className = activeZoneTool === 'append' ? '' : 'is-cut';
                pendingBoxTitle.textContent = activeZoneTool === 'append' ? '➕ Markiert zum Anfügen:' : '✂️ Markiert zum Abtrennen:';
                pendingBoxDesc.textContent = `${count.toLocaleString('de-DE')} Blöcke [X: ${rect.minX}..${rect.maxX}, Z: ${rect.minZ}..${rect.maxZ}]`;
                pendingCommitBox.style.display = 'block';

                renderAllMarkers();
                showFeedback('Bereich markiert! Klicke im Menü auf "Änderungen jetzt anwenden".', 'loading', 3500);

                dragAnchorWorld = null;
                dragAnchorBlock = null;
                return;
            }

            // C) Freie Zieh-Auswahl für neue Zone (beliebig viele Rechtecke sammeln)
            if (selectMode && hasDragged && p1 && p2 && !selectedZone) {
                e.preventDefault();
                e.stopPropagation();

                if (e.button === 0) {
                    const rect = boxFromPoints(p1.x, p1.z, Math.floor(p2.x), Math.floor(p2.z), chunkSnapCheckbox.checked);
                    freeSelectionRects.push(rect);
                }

                updateSelectionList();
                renderAllMarkers();
            }

            dragAnchorWorld = null;
            dragAnchorBlock = null;
        }, { capture: true });

        window.addEventListener('contextmenu', (e) => {
            if (selectMode || activeZoneTool) {
                e.preventDefault();
                e.stopPropagation();
            }
        }, { capture: true });
    }
    registerDragEvents();

    // 11. EINZEL-REQUEST AN DIE SERVER-API
    async function sendZoneApi(payload, statusMsg) {
        showFeedback(statusMsg, 'loading');

        const apiKey = keyInput.value.trim() || sessionStorage.getItem('coremod_claim_key');
        if (!apiKey) {
            showFeedback('Fehler: Bitte Admin API-Key eingeben!', 'error', 4000);
            return false;
        }

        try {
            const response = await fetch(getApiUrl(), {
                method: 'POST',
                headers: {
                    'Content-Type': 'application/json',
                    'X-API-Key': apiKey
                },
                body: JSON.stringify(payload)
            });

            const resText = await response.text();
            let resJson;
            try { resJson = JSON.parse(resText); } catch (e) {}
            if (!response.ok || (resJson && !resJson.success)) {
                throw new Error((resJson && resJson.error) || `HTTP ${response.status}: ${resText}`);
            }

            showFeedback(`✅ ${(resJson && resJson.message) || 'Gespeichert!'}`, 'success', 3000);
            await loadExistingClaims(false);
            return true;
        } catch (e) {
            showFeedback('Fehler: ' + e.message, 'error', 5000);
            return false;
        }
    }

    // 12. NEUE ZONE ERSTELLEN (IN EINEM REQUEST)
    document.getElementById('btn-claim-create').addEventListener('click', async () => {
        if (freeSelectionRects.length === 0) {
            showFeedback('Bitte zuerst mindestens ein Rechteck markieren oder eingeben!', 'error', 3000);
            return;
        }

        const customName = claimNewName.value.trim() || `Bauzone ${serverZones.length + 1}`;
        const rawPlayer = playerInput.value.trim();

        try {
            const players = [];
            if (rawPlayer) {
                showFeedback(`Suche Spieler "${rawPlayer}"...`, 'loading');
                players.push(await resolveUUID(rawPlayer));
            }

            const ok = await sendZoneApi({
                action: 'create',
                name: customName,
                dimension: currentDimension(),
                players,
                boxes: freeSelectionRects.map(toApiBox)
            }, `Erstelle "${customName}"...`);

            if (ok) {
                freeSelectionRects = [];
                updateSelectionList();
                playerInput.value = '';
                claimNewName.value = '';
                renderAllMarkers();
            }
        } catch (e) {
            showFeedback('Fehler: ' + e.message, 'error', 4000);
        }
    });

    // Beim Starten Zonen laden
    setTimeout(() => {
        if (keyInput.value.trim()) {
            loadExistingClaims(false);
        }
    }, 1000);
})();
