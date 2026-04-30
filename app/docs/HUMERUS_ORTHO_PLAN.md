# Humerus Ortho Mode — Implementation Plan

**Last updated:** 2026-04-28  
**Scope:** Fix skeleton mesh selection + build Humerus as AO integration test-case  
**Next milestone:** Humerus working end-to-end before expanding to full skeleton

---

## Current state (what exists)

| Item | Status |
|---|---|
| `ao.py` router + 4 endpoints | ✅ done |
| `ao_scrape.py` scraper | ✅ done (ran once — shallow) |
| `OrthoPanel.tsx` (tree + tabs) | ✅ done (generic, replace for humerus) |
| `orthoMeshMap.ts` | ✅ done |
| `AnatomyAtlas.tsx` ortho mode toggle | ✅ done |
| Scraped pages — proximal humerus | ✅ Approach + Further Reading only |
| Scraped pages — humeral shaft | ❌ only a stub |
| Scraped pages — distal humerus | ❌ only further-reading |
| `mesh_map.json` bone cleanName keys | ❌ missing "humerus", "radius", etc. |
| Fracture classification sub-pages | ❌ not scraped (likely JS-rendered) |
| Muscle insertion site suppression | ❌ not built |
| Innovative Humerus panel | ❌ not built |

---

## Problem 1 — Skeleton muscle insertion sites blocking bone selection

### Root cause
`skeletal.glb` (Z-Anatomy) includes both real bone meshes AND smaller attachment-marker meshes showing where muscles originate/insert on bone surfaces. These attachment meshes:
- Sit directly on top of the bone they annotate
- Capture the raycast click before the bone does
- Have no meaningful AO content, so clicking them just produces a highlight with no data
- Are distinct from real `Line`/`LineSegments` nodes (which are already hidden)

### Reference
Living Textbook (`D:\ML\Living Textbook\frontend\src\components\Viewer3D.jsx` lines 308-326) uses the exact dual-technique: `child.visible = false` + `child.raycast = () => {}`. MedOS `Viewer3D.tsx` already has this infrastructure via `hiddenMeshes` Set.

### Fix — what to implement

**File: `app/components/anatomy/Viewer3D.tsx`**

Add a helper at module scope (after `cleanName`):

```ts
// Detects muscle-attachment site meshes within the skeletal layer.
// These carry muscle names instead of bone names and block bone click-through.
const MUSCLE_KW = [
  "deltoid","bicep","tricep","pector","latissim","gluteus","gluteal",
  "quadricep","hamstring","gastrocnem","soleus","trapezius","rhomboid",
  "serratus","subscapular","supraspinatus","infraspinatus","teres",
  "brachialis","brachioradialis","pronator","supinator",
  "flexor","extensor","adductor","abductor","coracobrachialis",
  "iliopsoas","iliacus","psoas","piriformis","obturator","gemellus",
  "popliteus","tibialis","peroneus","fibularis","plantaris",
  "interosseus","lumbrical","thenar","hypothenar",
  "sternocleidomastoid","scalene","splenius","levator","erector",
  "multifidus","semispinalis","rectus","oblique",
];

export function isAttachmentSiteMesh(cleanName: string): boolean {
  const n = cleanName.toLowerCase();
  return MUSCLE_KW.some(kw => n.includes(kw));
}
```

**File: `app/components/anatomy/Viewer3D.tsx` — `LayerModel` component**

Add prop `boneOnlyMode?: boolean`. In the `useEffect` that handles `hiddenMeshes` (lines ~155-170), add a secondary pass:

```ts
// In the hiddenMeshes useEffect, add:
if (boneOnlyMode && layer.id === "skeletal") {
  scene.traverse((child) => {
    if (!(child as THREE.Mesh).isMesh || !child.name) return;
    const cn = cleanName(child.name);
    if (isAttachmentSiteMesh(cn)) {
      child.visible = false;
      if (!(child as any)._origRaycast) (child as any)._origRaycast = (child as THREE.Mesh).raycast.bind(child);
      (child as THREE.Mesh).raycast = () => {};
    }
  });
}
```

**File: `app/components/anatomy/Viewer3D.tsx` — `Viewer3D` main export**

Add `boneOnlyMode?: boolean` prop (default `false`). Thread it down to `LayerModel`.

**File: `app/components/anatomy/AnatomyAtlas.tsx`**

Pass `boneOnlyMode={orthoMode}` to `<Viewer3D>`. When `orthoMode` turns on, the attachment meshes instantly become click-transparent — no state needed.

**Visual toggle (nice-to-have):** Add a "Bone Only" chip in the top bar (auto-active when Ortho Mode is on, can also be toggled independently in normal anatomy mode for deeper structure access).

---

## Problem 2 — mesh_map.json doesn't map actual bone cleanNames

### Root cause
`mesh_map.json` was built from AO breadcrumb terms like `"proximal humerus"`. The GLB cleanNames are `"Humerus"`, `"Humerus (Right)"`, `"Humerus (Left)"` — these never match.

### Fix

**Edit `data/ao/mesh_map.json`** — manually add bone cleanName entries (do NOT overwrite existing keys):

```json
{
  ...(existing entries)...,

  "humerus": [
    "orthopedic-trauma/adult-trauma/proximal-humerus",
    "orthopedic-trauma/adult-trauma/humeral-shaft",
    "orthopedic-trauma/adult-trauma/distal-humerus"
  ],
  "humerus (right)": [
    "orthopedic-trauma/adult-trauma/proximal-humerus",
    "orthopedic-trauma/adult-trauma/humeral-shaft",
    "orthopedic-trauma/adult-trauma/distal-humerus"
  ],
  "humerus (left)": [
    "orthopedic-trauma/adult-trauma/proximal-humerus",
    "orthopedic-trauma/adult-trauma/humeral-shaft",
    "orthopedic-trauma/adult-trauma/distal-humerus"
  ],
  "femur": [
    "orthopedic-trauma/adult-trauma/proximal-femur",
    "orthopedic-trauma/adult-trauma/distal-femur"
  ],
  "femur (right)": ["orthopedic-trauma/adult-trauma/proximal-femur","orthopedic-trauma/adult-trauma/distal-femur"],
  "femur (left)":  ["orthopedic-trauma/adult-trauma/proximal-femur","orthopedic-trauma/adult-trauma/distal-femur"],
  "tibia": ["orthopedic-trauma/adult-trauma/proximal-tibia"],
  "tibia (right)": ["orthopedic-trauma/adult-trauma/proximal-tibia"],
  "tibia (left)":  ["orthopedic-trauma/adult-trauma/proximal-tibia"],
  "patella": ["orthopedic-trauma/adult-trauma/patella"],
  "patella (right)": ["orthopedic-trauma/adult-trauma/patella"],
  "patella (left)":  ["orthopedic-trauma/adult-trauma/patella"],
  "radius": ["orthopedic-trauma/adult-trauma/distal-forearm","orthopedic-trauma/adult-trauma/proximal-forearm"],
  "ulna":   ["orthopedic-trauma/adult-trauma/proximal-forearm"],
  "radius (right)": ["orthopedic-trauma/adult-trauma/distal-forearm","orthopedic-trauma/adult-trauma/proximal-forearm"],
  "radius (left)":  ["orthopedic-trauma/adult-trauma/distal-forearm","orthopedic-trauma/adult-trauma/proximal-forearm"]
}
```

After editing, restart the backend (LRU cache on `_mesh_map()` will reload).  
**Important:** `ao.py` line 85 lowercases the lookup key — all keys in mesh_map.json must be lowercase.

---

## Problem 3 — Scraper missed the fracture classification sub-pages

### Why
The AO site renders the fracture classification tree (Extraarticular 2-part / 3-part / Articular 4-part etc.) via React/Next.js client-side JavaScript. The `httpx` scraper only parses server-rendered HTML; it cannot see JS-injected `<a>` tags.

### Solution for Humerus MVP
Rather than rewriting the scraper with Playwright (too much work for MVP), use a **static classification data file** for humerus, grounded in the AO/OTA classification system, wired to the scraped approach/technique pages we DO have.

**Create `data/ao/humerus_classification.json`:**

```json
{
  "humerus": {
    "segments": [
      {
        "id": "proximal",
        "label": "Proximal Humerus",
        "ao_code": "11",
        "color": "#f59e0b",
        "slug": "orthopedic-trauma/adult-trauma/proximal-humerus",
        "groups": [
          {
            "id": "11-A",
            "label": "Extraarticular, 2-part",
            "ao_code": "11-A",
            "description": "Unifocal lesion — tuberosity or surgical neck",
            "complexity": 1,
            "variants": [
              { "id": "11-A1", "label": "Tuberosity fracture", "description": "Avulsion of GT or LT without surgical neck involvement" },
              { "id": "11-A2", "label": "Surgical neck, impaction", "description": "Impacted valgus/varus surgical neck" },
              { "id": "11-A3", "label": "Surgical neck, non-impacted", "description": "Displaced/angulated surgical neck" }
            ]
          },
          {
            "id": "11-B",
            "label": "Extraarticular, 3-part",
            "ao_code": "11-B",
            "description": "Bifocal lesion — GT/LT + surgical neck",
            "complexity": 2,
            "variants": [
              { "id": "11-B1", "label": "Tuberosity + impaction", "description": "GT or LT fracture with impacted surgical neck" },
              { "id": "11-B2", "label": "Tuberosity + dislocation", "description": "GT or LT with glenohumeral dislocation" },
              { "id": "11-B3", "label": "Metaphyseal extension", "description": "Large metaphyseal fragment" }
            ]
          },
          {
            "id": "11-C",
            "label": "Articular / 4-part",
            "ao_code": "11-C",
            "description": "Articular surface involved — high risk of AVN",
            "complexity": 3,
            "variants": [
              { "id": "11-C1", "label": "Slight displacement", "description": "Articular fragment with mild displacement" },
              { "id": "11-C2", "label": "Impaction", "description": "Articular fragment impacted (valgus/varus)" },
              { "id": "11-C3", "label": "Dislocation", "description": "Articular segment with glenohumeral dislocation" }
            ]
          }
        ],
        "approaches": "orthopedic-trauma/adult-trauma/proximal-humerus/approach/all-approaches",
        "preparation": "orthopedic-trauma/adult-trauma/proximal-humerus/preparation/all-preparations"
      },
      {
        "id": "shaft",
        "label": "Humeral Shaft",
        "ao_code": "12",
        "color": "#3b82f6",
        "slug": "orthopedic-trauma/adult-trauma/humeral-shaft",
        "groups": [
          {
            "id": "12-A",
            "label": "Simple",
            "ao_code": "12-A",
            "description": "Single fracture line — spiral, oblique or transverse",
            "complexity": 1,
            "variants": [
              { "id": "12-A1", "label": "Spiral", "description": "Spiral fracture — low energy, torsion" },
              { "id": "12-A2", "label": "Oblique ≥30°", "description": "Oblique fracture line >30°" },
              { "id": "12-A3", "label": "Transverse <30°", "description": "Transverse fracture — high energy" }
            ]
          },
          {
            "id": "12-B",
            "label": "Wedge",
            "ao_code": "12-B",
            "description": "Butterfly / wedge fragment with cortical contact maintained",
            "complexity": 2,
            "variants": [
              { "id": "12-B1", "label": "Spiral wedge", "description": "Spiral with butterfly fragment" },
              { "id": "12-B2", "label": "Bending wedge", "description": "Bending force wedge fragment" },
              { "id": "12-B3", "label": "Fragmented wedge", "description": "Comminuted intermediate fragment" }
            ]
          },
          {
            "id": "12-C",
            "label": "Complex",
            "ao_code": "12-C",
            "description": "No cortical contact after reduction — comminuted",
            "complexity": 3,
            "variants": [
              { "id": "12-C1", "label": "Spiral complex", "description": "Spiral multifragmentary" },
              { "id": "12-C2", "label": "Segmental", "description": "Two fracture lines — segmental bone" },
              { "id": "12-C3", "label": "Irregular complex", "description": "Highly comminuted, irregular" }
            ]
          }
        ],
        "approaches": null,
        "preparation": null
      },
      {
        "id": "distal",
        "label": "Distal Humerus",
        "ao_code": "13",
        "color": "#10b981",
        "slug": "orthopedic-trauma/adult-trauma/distal-humerus",
        "groups": [
          {
            "id": "13-A",
            "label": "Extra-articular",
            "ao_code": "13-A",
            "description": "Articular surface intact — metaphyseal fracture",
            "complexity": 1,
            "variants": [
              { "id": "13-A1", "label": "Apophyseal avulsion", "description": "Epicondyle/apophysis avulsion" },
              { "id": "13-A2", "label": "Metaphyseal simple", "description": "Simple metaphyseal fracture" },
              { "id": "13-A3", "label": "Metaphyseal multi-fragment", "description": "Comminuted metaphysis" }
            ]
          },
          {
            "id": "13-B",
            "label": "Partial articular",
            "ao_code": "13-B",
            "description": "One part of articular surface fractured",
            "complexity": 2,
            "variants": [
              { "id": "13-B1", "label": "Lateral sagittal", "description": "Capitellum / lateral condyle sagittal" },
              { "id": "13-B2", "label": "Medial sagittal", "description": "Trochlea / medial condyle sagittal" },
              { "id": "13-B3", "label": "Frontal", "description": "Capitellum / trochlea coronal shear" }
            ]
          },
          {
            "id": "13-C",
            "label": "Complete articular",
            "ao_code": "13-C",
            "description": "Both columns fractured — full articular disruption",
            "complexity": 3,
            "variants": [
              { "id": "13-C1", "label": "Simple articular + simple metaphyseal", "description": "T/Y fracture both columns simple" },
              { "id": "13-C2", "label": "Simple articular + multi-fragment metaphyseal", "description": "Comminuted metaphysis" },
              { "id": "13-C3", "label": "Multi-fragment articular", "description": "Articular + metaphyseal comminution" }
            ]
          }
        ],
        "approaches": "orthopedic-trauma/adult-trauma/distal-humerus/further-reading/intraoperative-imaging",
        "preparation": null
      }
    ]
  }
}
```

**Backend: add `/ao/bone/{bone_name}` endpoint in `ao.py`:**
```python
@router.get("/bone/{bone_name}")
def get_bone_classification(bone_name: str):
    """Returns static AO classification data for a named bone."""
    p = AO_DATA_PATH / f"{bone_name.lower()}_classification.json"
    if not p.exists():
        raise HTTPException(status_code=404, detail=f"No classification data for {bone_name}")
    data = json.loads(p.read_text(encoding="utf-8"))
    return data.get(bone_name.lower(), {})
```

---

## Problem 4 — Innovative Humerus Panel UI

### Design: "Bone Navigator" — 3-step drill-down

Replace the generic OrthoPanel tree+tabs with a bone-specific drill-down when `selectedMesh` matches "humerus".

**3 views, each a separate React state:**

```
SEGMENT VIEW → CLASSIFICATION VIEW → TREATMENT VIEW
```

---

### View 1: Segment Selector

Layout: full panel width, centered.

- Header: `🦴 Humerus` with a `← Back` button (if already drilled in)
- Bone schematic: SVG silhouette of a humerus (or use the AO thumbnail) with 3 colored zones:
  - Proximal (amber `#f59e0b`) — click → go to proximal classification
  - Shaft (blue `#3b82f6`) — click → shaft classification
  - Distal (green `#10b981`) — click → distal classification
- Below schematic: 3 large clickable segment cards with:
  - Color-coded left accent bar
  - AO code badge (`11`, `12`, `13`)
  - Segment label
  - Short description ("Surgical neck, tuberosity…")
  - Arrow `→`

```
┌─────────────────────────────────────┐
│  🦴 Humerus                         │
│                                     │
│     [SVG bone with 3 zones]         │
│                                     │
│  ■ 11 · Proximal Humerus     →      │
│  ■ 12 · Humeral Shaft        →      │
│  ■ 13 · Distal Humerus       →      │
└─────────────────────────────────────┘
```

---

### View 2: Classification Cards

Layout: scrollable card grid inside the panel.

- Header: `← Proximal Humerus (11)` with amber accent
- AO/OTA group cards (11-A, 11-B, 11-C):
  - Card header: Group code + label (e.g., "11-A · Extraarticular, 2-part")
  - Complexity dots: `● ○ ○` / `● ● ○` / `● ● ●` (1-3 filled)
  - Description text
  - Expandable: chevron to show variant sub-list (11-A1, 11-A2, 11-A3)
  - "View Approach" button → loads AO approach page in side body
  - Selecting a variant → View 3

```
┌─────────────────────────────────────┐
│ ← Proximal Humerus  [11]            │
│─────────────────────────────────────│
│ ┌─ 11-A · Extraarticular, 2-part ──┐│
│ │ Complexity: ● ○ ○                ││
│ │ Unifocal — tuberosity or SN...   ││
│ │ ▸ 11-A1 Tuberosity fracture      ││
│ │ ▸ 11-A2 Surgical neck, impacted  ││
│ │ ▸ 11-A3 Surgical neck, displaced ││
│ │              [View Approach →]   ││
│ └──────────────────────────────────┘│
│ ┌─ 11-B · Extraarticular, 3-part ──┐│
│ │ Complexity: ● ● ○                ││
│ │ Bifocal — GT/LT + surgical...    ││
│ └──────────────────────────────────┘│
│ ┌─ 11-C · Articular / 4-part ──────┐│
│ │ Complexity: ● ● ●                ││
│ │ Articular surface involved...    ││
│ └──────────────────────────────────┘│
└─────────────────────────────────────┘
```

---

### View 3: Treatment Panel

Layout: vertical scroll. This is where the scraped AO HTML content renders.

- Header: `← 11-A · Extraarticular, 2-part`
- If scraped page exists for this variant → render the AO tabbed content (Diagnosis / Indications / Approach / Aftercare) from OrthoPanel's existing `<div dangerouslySetInnerHTML>` renderer
- If no scraped page → show the group-level approach page link + a "Data not scraped yet" notice
- Below: "Related approaches" chips linking to the scraped approach pages

---

### Component architecture

**New file: `app/components/anatomy/HumerusPanel.tsx`**

```tsx
type HumerusView =
  | { type: "segments" }
  | { type: "classification"; segmentId: "proximal" | "shaft" | "distal" }
  | { type: "treatment"; groupId: string; variantId?: string };

export default function HumerusPanel({
  onFocusSegment,
  onClose,
}: {
  onFocusSegment: (meshName: string) => void;
  onClose: () => void;
})
```

Fetch `GET /ao/bone/humerus` on mount → `HumerusData` (the classification JSON).  
State: `view: HumerusView` — drives which sub-view renders.

---

### Wire into `AnatomyAtlas.tsx`

In the right panel section, when `orthoMode && selectedMesh`:
- If `selectedMesh.toLowerCase().includes("humerus")` → render `<HumerusPanel>` instead of `<OrthoPanel>`
- Otherwise → `<OrthoPanel>` (generic fallback)

```tsx
{orthoMode && selectedMesh && (
  selectedMesh.toLowerCase().includes("humerus")
    ? <HumerusPanel onFocusSegment={handleFocusMesh} onClose={() => setSelectedMesh(null)} />
    : <OrthoPanel selectedMesh={selectedMesh} onFocusMesh={handleFocusMesh} onClose={() => setSelectedMesh(null)} />
)}
```

---

## Implementation order (for executing agent)

Do in this exact order — each step is independently testable:

1. **`mesh_map.json`** — manually add bone cleanName entries (5 min). Restart backend. Test: `curl /ao/mesh?name=humerus` → returns 3 slugs.

2. **`data/ao/humerus_classification.json`** — create the static classification file above (copy from this doc). Test: `curl /ao/bone/humerus` → returns JSON with 3 segments.

3. **`ao.py`** — add `GET /ao/bone/{bone_name}` endpoint. 10 lines.

4. **`Viewer3D.tsx`** — add `isAttachmentSiteMesh()` helper + `boneOnlyMode` prop to `LayerModel` and main export. Follow the dual-technique (visible=false + raycast=(()=>{})). No new state needed — just a prop.

5. **`AnatomyAtlas.tsx`** — pass `boneOnlyMode={orthoMode}` to `<Viewer3D>`. Also add "Bone Only" chip in top bar that can toggle `boneOnlyMode` independently.

6. **`HumerusPanel.tsx`** — new component. Fetch `/ao/bone/humerus`. Implement 3-view drill-down. Wire "View Approach" button to load approach slug in a right-side AO HTML renderer (reuse existing `dangerouslySetInnerHTML` pattern from OrthoPanel).

7. **`AnatomyAtlas.tsx` (again)** — conditionally render `<HumerusPanel>` vs `<OrthoPanel>` based on selected mesh name.

8. **Testing checklist (run before declaring done):**
   - [ ] Enter Ortho Mode → only skeletal + joints visible
   - [ ] Click the humerus mesh → `HumerusPanel` appears
   - [ ] Muscle attachment meshes on humerus no longer intercept clicks
   - [ ] Segment view shows 3 zones (Proximal/Shaft/Distal)
   - [ ] Clicking Proximal → classification cards for 11-A/B/C with complexity dots
   - [ ] Expanding a group → variant list shows
   - [ ] "View Approach" → AO approach HTML renders in panel body
   - [ ] `← Back` navigates up through each view
   - [ ] Clicking Shaft / Distal segments works (shows their classification cards)
   - [ ] Toggle Ortho Mode off → StructurePanel returns, other layers restore
   - [ ] Offline (no network) — panel still loads (data from local backend)

---

## What NOT to touch

- `Viewer3D.tsx` `Scene` component structure (complex; only add the `boneOnlyMode` prop flow)
- `OrthoPanel.tsx` (keep for non-humerus bones; only add HumerusPanel as an override)
- `ao_scrape.py` (don't modify; scraper limitation is acceptable for MVP)
- The existing `hiddenMeshes` mechanism in `AnatomyAtlas` (boneOnlyMode is a separate pass inside LayerModel, not via state)

---

## After humerus works — expansion roadmap

1. Run scraper with Playwright (instead of httpx) to capture JS-rendered fracture classification pages → replace static JSON with real AO data
2. Build similar panels for: Femur (proximal/distal), Tibia (proximal/shaft/distal/plafond), Radius/Ulna
3. Add AO/OTA code search: type "11-C3" → jumps to that fracture variant
4. Skill-level filter at the top of classification view
5. 3D fracture overlay: when a classification card is selected, show a 3D fracture line approximation on the bone
