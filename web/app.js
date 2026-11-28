const API = 'https://us-central1-etrain-prod.cloudfunctions.net';

const state = { trains: [], query: '', country: '', is3d: true };

const COLORS = {
  OFFICIAL_LIVE: '#34D399',
  COMMUNITY_LIVE: '#60A5FA',
  SCHEDULE_ESTIMATED: '#FBBF24',
  STALE_DATA: '#F97316',
  NOT_AVAILABLE: '#94A3B8'
};

const map = new maplibregl.Map({
  container: 'map',
  style: 'https://demotiles.maplibre.org/style.json',
  center: [20, 30],
  zoom: 2.2,
  pitch: 45,
  attributionControl: true
});
map.addControl(new maplibregl.NavigationControl({ visualizePitch: true }), 'bottom-right');

map.on('load', () => {
  map.addSource('trains', { type: 'geojson', data: emptyFC() });
  map.addLayer({
    id: 'trains-glow',
    type: 'circle',
    source: 'trains',
    paint: {
      'circle-radius': 16,
      'circle-color': ['get', 'color'],
      'circle-opacity': 0.18
    }
  });
  map.addLayer({
    id: 'trains-dot',
    type: 'circle',
    source: 'trains',
    paint: {
      'circle-radius': 6,
      'circle-color': ['get', 'color'],
      'circle-stroke-width': 1.5,
      'circle-stroke-color': '#0A1020'
    }
  });
  loadData();
  setInterval(loadData, 30000);
});

function emptyFC() { return { type: 'FeatureCollection', features: [] }; }

async function loadData() {
  try {
    const res = await fetch(`${API}/proxyTrains`);
    if (!res.ok) throw new Error(res.status);
    const json = await res.json();
    state.trains = Array.isArray(json.trains) ? json.trains : [];
    populateCountries();
    render();
  } catch (e) {
    console.warn('Feed unavailable — keeping last known data', e);
  }
}

function populateCountries() {
  const sel = document.getElementById('countryFilter');
  const have = new Set([...sel.options].map(o => o.value));
  [...new Set(state.trains.map(t => t.countryIso))].sort().forEach(iso => {
    if (!have.has(iso)) sel.add(new Option(iso, iso));
  });
}

function filtered() {
  const q = state.query.toLowerCase();
  return state.trains.filter(t => {
    if (state.country && t.countryIso !== state.country) return false;
    if (!q) return true;
    return (t.trainName || '').toLowerCase().includes(q)
        || (t.trainNumber || '').toLowerCase().includes(q);
  });
}

function render() {
  const list = filtered();
  const fc = emptyFC();
  for (const t of list) {
    if (t.lat == null || t.lon == null) continue;
    fc.features.push({
      type: 'Feature',
      geometry: { type: 'Point', coordinates: [t.lon, t.lat] },
      properties: {
        id: t.trainId,
        name: t.trainName,
        number: t.trainNumber || '',
        country: t.countryIso,
        operator: t.operatorId,
        speed: t.speedKph ?? '—',
        level: t.level,
        color: COLORS[t.level] || COLORS.NOT_AVAILABLE
      }
    });
  }
  map.getSource('trains')?.setData(fc);
}

map.on('click', 'trains-dot', (e) => {
  const p = e.features[0].properties;
  document.getElementById('panel').classList.remove('hidden');
  document.getElementById('pName').textContent = p.name;
  document.getElementById('pMeta').textContent = `${p.country} · ${p.operator} · #${p.number}`;
  document.getElementById('pSpeed').textContent = p.speed;
  const st = document.getElementById('pStatus');
  st.textContent = String(p.level).replace(/_/g, ' ');
  st.style.color = COLORS[p.level] || COLORS.NOT_AVAILABLE;
  document.getElementById('pUpdated').textContent = 'Source: ' + p.id;
});
map.on('mouseenter', 'trains-dot', () => map.getCanvas().style.cursor = 'pointer');
map.on('mouseleave', 'trains-dot', () => map.getCanvas().style.cursor = '');

document.getElementById('search').addEventListener('input', e => {
  state.query = e.target.value; render();
});
document.getElementById('countryFilter').addEventListener('change', e => {
  state.country = e.target.value; render();
});
document.getElementById('btn3d').addEventListener('click', e => {
  state.is3d = !state.is3d;
  e.target.textContent = state.is3d ? '3D' : '2D';
  map.easeTo({ pitch: state.is3d ? 45 : 0, duration: 700 });
});
document.getElementById('closePanel').addEventListener('click', () => {
  document.getElementById('panel').classList.add('hidden');
});
