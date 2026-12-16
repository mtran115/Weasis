/*
 * Copyright (c) 2026 Weasis Team and other contributors.
 *
 * This program and the accompanying materials are made available under the terms of the Eclipse
 * Public License 2.0 which is available at https://www.eclipse.org/legal/epl-2.0, or the Apache
 * License, Version 2.0 which is available at https://www.apache.org/licenses/LICENSE-2.0.
 *
 * SPDX-License-Identifier: EPL-2.0 OR Apache-2.0
 */
package org.weasis.dicom.reportcomposer;

import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.KeyEventDispatcher;
import java.awt.KeyboardFocusManager;
import java.awt.MouseInfo;
import java.awt.Point;
import java.awt.PointerInfo;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.ComponentListener;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.MouseWheelEvent;
import java.awt.geom.Ellipse2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import javax.swing.JComponent;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.UIManager;
import javax.swing.text.JTextComponent;
import org.weasis.core.api.gui.util.GuiUtils;
import org.weasis.core.ui.editor.image.DefaultView2d;
import org.weasis.dicom.reportcomposer.SpineFindingBuilder.AlignmentFinding;
import org.weasis.dicom.reportcomposer.SpineFindingBuilder.Laterality;
import org.weasis.dicom.reportcomposer.SpineFindingBuilder.LevelSelection;
import org.weasis.dicom.reportcomposer.SpineFindingBuilder.ListhesisDirection;
import org.weasis.dicom.reportcomposer.SpineFindingBuilder.ListhesisSelection;
import org.weasis.dicom.reportcomposer.SpineFindingBuilder.ProtrusionLocation;
import org.weasis.dicom.reportcomposer.SpineFindingBuilder.Selection;
import org.weasis.dicom.reportcomposer.SpineFindingBuilder.Severity;
import org.weasis.dicom.reportcomposer.SpineFindingBuilder.SpineRegion;
import org.weasis.dicom.reportcomposer.SpineFormPanel.LevelControls;

/**
 * Interactive Sagittal + Axial mini-anatomy HUD overlaid on a viewport for Lumbar and Cervical
 * Spine MRI reading. Designed for TourBox + mouse input: zero keyboard chords required.
 */
final class SpineAnatomyHud extends JComponent {
  private static final String POSITION_KEY = "reportcomposer.spineAnatomyHud.position";
  private static final String LEGACY_POSITION_KEY = "reportcomposer.lumbarAnatomyHud.position";
  private static final int VIEWPORT = 2;
  static final int HUD_WIDTH = 412;
  static final int HUD_HEIGHT = 290;
  static final int HEADER_HEIGHT = 22;
  private static final double UI_SCALE = 0.78;
  static final int DISPLAY_WIDTH = (int) Math.round(HUD_WIDTH * UI_SCALE);
  static final int DISPLAY_HEIGHT = (int) Math.round(HUD_HEIGHT * UI_SCALE);
  static final int DISPLAY_HEADER = (int) Math.round(HEADER_HEIGHT * UI_SCALE);
  private static final int MARGIN = 10;
  private static final float IDLE_ALPHA = 0.08f;
  private static final int FLASH_HOLD_MS = 350;
  private static final int FADE_OUT_MS = 240;

  private static final Color BG_ACTIVE = new Color(13, 17, 24, 230);
  private static final Color PANEL_FILL = new Color(255, 255, 255, 13);
  private static final Color PANEL_BORDER = new Color(255, 255, 255, 36);
  private static final Color CHIP_FILL = new Color(255, 255, 255, 22);
  private static final Color CHIP_HOVER = new Color(255, 255, 255, 48);
  private static final Color CHIP_BORDER = new Color(255, 255, 255, 58);
  private static final Color TEXT = new Color(238, 242, 248);
  private static final Color DIM = new Color(148, 160, 178);
  private static final Color BLUE = new Color(59, 130, 246);
  private static final Color CYAN = new Color(14, 165, 233);
  private static final Color ROSE = new Color(236, 72, 153);
  private static final Color PURPLE = new Color(168, 85, 247);
  private static final Color AMBER = new Color(245, 158, 11);
  private static final Color ORANGE = new Color(249, 115, 22);
  private static final Color RED = new Color(239, 68, 68);
  private static final Color TEAL = new Color(20, 184, 166);

  private static final List<ProtrusionLocation> ARC_LOCATIONS =
      List.of(
          ProtrusionLocation.RIGHT_FORAMINAL,
          ProtrusionLocation.RIGHT_SUBARTICULAR,
          ProtrusionLocation.RIGHT_CENTRAL,
          ProtrusionLocation.CENTRAL,
          ProtrusionLocation.LEFT_CENTRAL,
          ProtrusionLocation.LEFT_SUBARTICULAR,
          ProtrusionLocation.LEFT_FORAMINAL);

  private static final List<Severity> SEVERITIES =
      List.of(Severity.MILD, Severity.MODERATE, Severity.SEVERE);

  private final Timer attachTimer = new Timer(400, event -> attach());
  private final Timer fadeTimer = new Timer(16, event -> tickFade());
  private final ComponentListener canvasResize =
      new ComponentAdapter() {
        @Override
        public void componentResized(ComponentEvent event) {
          place();
        }
      };
  private final KeyEventDispatcher keyDispatcher = this::dispatchKey;
  private boolean keysInstalled;

  private final Font font;
  private final Font small;
  private final Font bold;
  private final Font tiny;

  private final Set<SpineFormPanel> watchedForms = java.util.Collections.newSetFromMap(
      new java.util.IdentityHashMap<>());
  private final Map<SpineRegion, String> activeLevelByRegion = new EnumMap<>(SpineRegion.class);
  private SpineFormPanel form;
  private DefaultView2d<?> canvas;
  private String activeLevel = "L4-5";
  private boolean hover;
  private boolean collapsed;
  private boolean refreshQueued;
  private long fadeStartAt;
  private float alpha = IDLE_ALPHA;
  private Point offset;
  private Point dragStart;
  private Boolean spondylosisDragTarget;
  private String hoveredZoneId;
  private List<Zone> zones = List.of();
  private long version;
  private BufferedImage cache;
  private Look cachedLook;

  SpineAnatomyHud() {
    Font base = UIManager.getFont("Label.font");
    Font root = base == null ? new Font(Font.SANS_SERIF, Font.PLAIN, 11) : base;
    font = root.deriveFont(11f);
    bold = root.deriveFont(Font.BOLD, 11f);
    small = root.deriveFont(10f);
    tiny = root.deriveFont(Font.BOLD, 9f);
    setOpaque(false);
    setFocusable(false);
    Mouse mouse = new Mouse();
    addMouseListener(mouse);
    addMouseMotionListener(mouse);
    addMouseWheelListener(mouse);
  }

  void installKeys() {
    if (keysInstalled) return;
    KeyboardFocusManager.getCurrentKeyboardFocusManager().addKeyEventDispatcher(keyDispatcher);
    keysInstalled = true;
  }

  void uninstallKeys() {
    if (!keysInstalled) return;
    KeyboardFocusManager.getCurrentKeyboardFocusManager().removeKeyEventDispatcher(keyDispatcher);
    keysInstalled = false;
  }

  private boolean dispatchKey(KeyEvent event) {
    if (event.getID() != KeyEvent.KEY_PRESSED || !isActive()) return false;
    if (KeyboardFocusManager.getCurrentKeyboardFocusManager().getFocusOwner()
        instanceof JTextComponent) {
      return false;
    }
    int code = event.getKeyCode();
    if (code == KeyEvent.VK_F13) {
      togglePopAtCursor();
      return true;
    }
    if (code == KeyEvent.VK_F14) {
      stepLevel(-1);
      return true;
    }
    if (code == KeyEvent.VK_F15) {
      stepLevel(1);
      return true;
    }
    return false;
  }

  /** Attaches the HUD to a lumbar or cervical spine form, or hides it when null. */
  void setForm(SpineFormPanel next) {
    if (form == next) return;
    form = next;
    hoveredZoneId = null;
    spondylosisDragTarget = null;
    if (next != null) {
      List<String> levels = next.levelNames();
      String remembered = activeLevelByRegion.get(next.region());
      if (remembered != null && levels.contains(remembered)) {
        activeLevel = remembered;
      } else {
        activeLevel = defaultLevel(next.region(), levels);
        activeLevelByRegion.put(next.region(), activeLevel);
      }
      if (watchedForms.add(next)) {
        ComposerFormState.watch(next, () -> formChanged(next));
      }
      attachTimer.start();
    } else {
      attachTimer.stop();
      fadeTimer.stop();
      hover = false;
      alpha = IDLE_ALPHA;
    }
    rebuildZones();
    attach();
    refresh();
  }

  private static String defaultLevel(SpineRegion region, List<String> levels) {
    if (levels.isEmpty()) return "";
    String preferred = region == SpineRegion.CERVICAL ? "C5-6" : "L4-5";
    return levels.contains(preferred) ? preferred : levels.getFirst();
  }

  boolean isActive() {
    return form != null && form.isVisible();
  }

  boolean isCollapsed() {
    return collapsed;
  }

  void setCollapsed(boolean collapsed) {
    if (this.collapsed == collapsed) return;
    this.collapsed = collapsed;
    refresh();
  }

  /**
   * TourBox-friendly summon/toggle: if collapsed, pops open right next to the current mouse cursor
   * (on whichever visible viewport the cursor is over); if already open, collapses out of the way.
   */
  void togglePopAtCursor() {
    if (form == null || !form.isVisible()) return;
    if (!collapsed) {
      collapsed = true;
      refresh();
      return;
    }
    collapsed = false;
    DefaultView2d<?> pointerCanvas = canvasUnderPointer();
    if (pointerCanvas != null) attachTo(pointerCanvas);
    else attach();
    if (canvas != null) {
      PointerInfo info = MouseInfo.getPointerInfo();
      if (info != null) {
        Point cursor = new Point(info.getLocation());
        SwingUtilities.convertPointFromScreen(cursor, canvas);
        int preferredX = cursor.x + 22;
        if (preferredX + DISPLAY_WIDTH > canvas.getWidth() - MARGIN) {
          preferredX = cursor.x - DISPLAY_WIDTH - 22;
        }
        int preferredY = cursor.y - DISPLAY_HEIGHT / 2;
        offset =
            new Point(
                clamp(
                    preferredX,
                    MARGIN,
                    Math.max(MARGIN, canvas.getWidth() - DISPLAY_WIDTH - MARGIN)),
                clamp(
                    preferredY,
                    MARGIN,
                    Math.max(MARGIN, canvas.getHeight() - DISPLAY_HEIGHT - MARGIN)));
      }
    }
    bumpFlash();
    place();
    repaint();
  }

  String activeLevelName() {
    return activeLevel;
  }

  void selectLevel(String level) {
    if (form == null || form.level(level) == null) return;
    if (!Objects.equals(activeLevel, level)) {
      activeLevel = level;
      activeLevelByRegion.put(form.region(), level);
      bumpFlash();
      rebuildZones();
      refresh();
    }
  }

  /** Steps the active spine level up (-1) or down (+1) along the spine. */
  boolean stepLevel(int delta) {
    if (form == null || delta == 0) return false;
    List<String> levels = form.levelNames();
    if (levels.isEmpty()) return false;
    int index = levels.indexOf(activeLevel);
    if (index < 0) index = 0;
    int next = clamp(index + delta, 0, levels.size() - 1);
    if (next == index) return false;
    activeLevel = levels.get(next);
    activeLevelByRegion.put(form.region(), activeLevel);
    bumpFlash();
    rebuildZones();
    refresh();
    return true;
  }

  private void formChanged(SpineFormPanel source) {
    if (source != form) return;
    bumpFlash();
    refresh();
  }

  private void bumpFlash() {
    if (hover) {
      alpha = 1f;
      fadeTimer.stop();
      repaint();
      return;
    }
    startFade(FLASH_HOLD_MS);
  }

  private void startFade(int holdMs) {
    alpha = 1f;
    fadeStartAt = System.currentTimeMillis() + holdMs;
    if (!fadeTimer.isRunning()) fadeTimer.start();
    repaint();
  }

  private void tickFade() {
    if (hover) {
      alpha = 1f;
      fadeTimer.stop();
      repaint();
      return;
    }
    long elapsed = System.currentTimeMillis() - fadeStartAt;
    if (elapsed <= 0) {
      alpha = 1f;
      return;
    }
    float t = Math.min(1f, elapsed / (float) FADE_OUT_MS);
    float eased = 1f - (1f - t) * (1f - t);
    alpha = 1f - (1f - IDLE_ALPHA) * eased;
    repaint();
    if (t >= 1f) {
      alpha = IDLE_ALPHA;
      fadeTimer.stop();
    }
  }

  float currentAlpha() {
    return hover ? 1f : alpha;
  }

  private Point toLogical(Point point) {
    double sx = getWidth() > 0 ? getWidth() / (double) HUD_WIDTH : UI_SCALE;
    double logicalH = collapsed ? HEADER_HEIGHT : HUD_HEIGHT;
    double sy = getHeight() > 0 ? getHeight() / logicalH : UI_SCALE;
    return new Point((int) Math.round(point.x / sx), (int) Math.round(point.y / sy));
  }

  private void attach() {
    DefaultView2d<?> target =
        form != null && form.isDisplayable() && form.isVisible() ? targetCanvas() : null;
    attachTo(target);
  }

  private void attachTo(DefaultView2d<?> target) {
    if (target == canvas) return;
    if (canvas != null) {
      canvas.removeComponentListener(canvasResize);
      canvas.remove(this);
      canvas.repaint();
    }
    canvas = target;
    if (canvas != null) {
      canvas.add(this);
      canvas.addComponentListener(canvasResize);
      place();
    }
  }

  private static DefaultView2d<?> targetCanvas() {
    var canvases = DicomContextReader.visibleCanvases();
    return canvases.stream()
        .filter(viewport -> viewport.viewportNumber() == VIEWPORT)
        .findFirst()
        .or(() -> canvases.stream().findFirst())
        .map(DicomContextReader.ViewportCanvas::canvas)
        .orElse(null);
  }

  private static DefaultView2d<?> canvasUnderPointer() {
    PointerInfo info = MouseInfo.getPointerInfo();
    if (info == null) return null;
    Point screen = info.getLocation();
    for (var viewport : DicomContextReader.visibleCanvases()) {
      DefaultView2d<?> view = viewport.canvas();
      if (!view.isShowing()) continue;
      Point local = new Point(screen);
      SwingUtilities.convertPointFromScreen(local, view);
      if (view.contains(local)) return view;
    }
    return null;
  }

  private void refresh() {
    if (refreshQueued) return;
    refreshQueued = true;
    SwingUtilities.invokeLater(
        () -> {
          refreshQueued = false;
          rebuildZones();
          place();
          repaint();
        });
  }

  private void place() {
    if (canvas == null || form == null) return;
    if (offset == null) offset = savedOffset();
    int width = Math.min(DISPLAY_WIDTH, Math.max(200, canvas.getWidth() - 2 * MARGIN));
    int wantedHeight = collapsed ? DISPLAY_HEADER : DISPLAY_HEIGHT;
    int height = Math.min(wantedHeight, Math.max(DISPLAY_HEADER, canvas.getHeight() - 2 * MARGIN));
    int x = clamp(offset.x, 0, Math.max(0, canvas.getWidth() - width));
    int y = clamp(offset.y, 0, Math.max(0, canvas.getHeight() - height));
    setBounds(x, y, width, height);
    version++;
  }

  // -----------------------------------------------------------------------------------------------
  // Zone layout and hit testing

  void rebuildZones() {
    if (form == null) {
      zones = List.of();
      version++;
      return;
    }
    List<Zone> built = new ArrayList<>();
    Selection selection = form.selection();
    SpineRegion region = form.region();
    LevelControls activeControls = form.level(activeLevel);
    LevelSelection level = activeControls != null ? activeControls.selection() : null;
    ListhesisSelection listhesis = activeControls != null ? activeControls.listhesisSelection() : null;

    // --- Left pane: Sagittal column (x: 8..134) ---
    int sagX = 8;
    int sagW = 126;

    // Alignment row (y: 28..48)
    if (region == SpineRegion.CERVICAL) {
      built.add(
          Zone.rect(
              "align:str",
              new Rectangle(sagX, 28, 61, 20),
              "Straight",
              form.straightening(),
              BLUE,
              () -> form.setStraightening(!form.straightening()),
              () -> form.setStraightening(false),
              null));
      built.add(
          Zone.rect(
              "align:rev",
              new Rectangle(sagX + 65, 28, 61, 20),
              "Reversal",
              form.reversal(),
              PURPLE,
              () -> form.setReversal(!form.reversal()),
              () -> form.setReversal(false),
              null));
    } else {
      built.add(
          Zone.rect(
              "align:str",
              new Rectangle(sagX, 28, 38, 20),
              "Str",
              form.straightening(),
              BLUE,
              () -> form.setStraightening(!form.straightening()),
              () -> form.setStraightening(false),
              null));

      AlignmentFinding scoliosis = form.lumbarScoliosis();
      Severity scolSev = form.lumbarScoliosisSeverity();
      built.add(
          Zone.rect(
              "align:dex",
              new Rectangle(sagX + 41, 28, 41, 20),
              scoliosis == AlignmentFinding.LUMBAR_DEXTROSCOLIOSIS
                  ? "Dex " + severityDigit(scolSev)
                  : "Dex",
              scoliosis == AlignmentFinding.LUMBAR_DEXTROSCOLIOSIS,
              severityColor(
                  scoliosis == AlignmentFinding.LUMBAR_DEXTROSCOLIOSIS ? scolSev : Severity.NONE),
              () -> stepScoliosis(AlignmentFinding.LUMBAR_DEXTROSCOLIOSIS, 1, true),
              () -> form.setLumbarScoliosis(AlignmentFinding.NONE, Severity.NONE),
              delta -> stepScoliosis(AlignmentFinding.LUMBAR_DEXTROSCOLIOSIS, delta, false)));
      built.add(
          Zone.rect(
              "align:lev",
              new Rectangle(sagX + 85, 28, 41, 20),
              scoliosis == AlignmentFinding.LUMBAR_LEVOSCOLIOSIS
                  ? "Lev " + severityDigit(scolSev)
                  : "Lev",
              scoliosis == AlignmentFinding.LUMBAR_LEVOSCOLIOSIS,
              severityColor(
                  scoliosis == AlignmentFinding.LUMBAR_LEVOSCOLIOSIS ? scolSev : Severity.NONE),
              () -> stepScoliosis(AlignmentFinding.LUMBAR_LEVOSCOLIOSIS, 1, true),
              () -> form.setLumbarScoliosis(AlignmentFinding.NONE, Severity.NONE),
              delta -> stepScoliosis(AlignmentFinding.LUMBAR_LEVOSCOLIOSIS, delta, false)));
    }

    // Spondylosis header (y: 53..72)
    boolean spondOn = form.spondylosis();
    List<String> spondLevels = form.spondylosisLevels();
    String spondLabel =
        !spondOn
            ? "Spond: OFF"
            : spondLevels.isEmpty()
                ? "Spond: ALL"
                : "Spond: " + spondLevels.size() + " lvl" + (spondLevels.size() == 1 ? "" : "s");
    built.add(
        Zone.rect(
            "spond:all",
            new Rectangle(sagX, 53, sagW, 19),
            spondLabel,
            spondOn,
            AMBER,
            () -> {
              if (!form.spondylosis()) form.setSpondylosis(true);
              else if (!form.spondylosisLevels().isEmpty()) {
                for (String lvl : List.copyOf(form.spondylosisLevels())) {
                  form.setSpondylosisAt(lvl, false);
                }
              } else {
                form.setSpondylosis(false);
              }
            },
            () -> form.setSpondylosis(false),
            null));

    // Sagittal level rows (6 levels for both Lumbar and Cervical, y: 76..250 -> 29px each)
    List<String> levels = form.levelNames();
    int rowHeight = 29;
    int startY = 76;
    for (int i = 0; i < levels.size(); i++) {
      String lvlName = levels.get(i);
      int y = startY + i * rowHeight;
      boolean isSelected = lvlName.equals(activeLevel);
      boolean hasSpond = spondLevels.contains(lvlName);
      built.add(
          Zone.rect(
              "level:" + lvlName,
              new Rectangle(sagX, y, sagW - 25, rowHeight - 2),
              lvlName,
              isSelected,
              BLUE,
              () -> selectLevel(lvlName),
              null,
              this::stepLevel));
      built.add(
          Zone.rect(
              "spond:" + lvlName,
              new Rectangle(sagX + sagW - 23, y + 3, 22, rowHeight - 8),
              "S",
              hasSpond,
              AMBER,
              () -> form.setSpondylosisAt(lvlName, !form.spondylosisLevels().contains(lvlName)),
              () -> form.setSpondylosisAt(lvlName, false),
              null));
    }

    // --- Right pane: Axial cross-section for active level (x: 142..404) ---
    if (activeControls != null && level != null) {
      int axX = 142;
      int axW = 262;

      // 1. Bulge outer arc band (y: 28..49)
      built.add(
          Zone.shape(
              "disc:bulge",
              new RoundRectangle2D.Double(axX + 24, 28, axW - 48, 20, 18, 18),
              "BULGE",
              level.bulge(),
              CYAN,
              () -> activeControls.toggle('B'),
              () -> activeControls.set('B', false),
              null));

      // 2. 7-sector posterior disc arc (y: 52..78)
      List<ProtrusionLocation> activeLocs =
          level.protrusion()
              ? level.protrusionLocations()
              : level.extrusion() ? level.extrusionLocations() : List.of();
      Color herniationColor = level.extrusion() ? ROSE : BLUE;
      int sectorW = 35;
      int sectorGap = 2;
      int arcStartX =
          axX
              + (axW - (ARC_LOCATIONS.size() * sectorW + (ARC_LOCATIONS.size() - 1) * sectorGap))
                  / 2;
      int[] archDrop = {6, 2, 0, 0, 0, 2, 6};
      for (int i = 0; i < ARC_LOCATIONS.size(); i++) {
        ProtrusionLocation loc = ARC_LOCATIONS.get(i);
        int sx = arcStartX + i * (sectorW + sectorGap);
        int sy = 52 + archDrop[i];
        boolean locOn = level.hasDiscHerniation() && activeLocs.contains(loc);
        built.add(
            Zone.rect(
                "disc:loc:" + loc.name(),
                new Rectangle(sx, sy, sectorW, 20),
                shortSectorLabel(loc),
                locOn,
                herniationColor,
                () -> clickDiscSector(activeControls, loc, false),
                () -> clickDiscSector(activeControls, loc, true),
                null));
      }

      // 3. Disc mode & extras row (y: 83..102)
      boolean broadOn =
          level.hasDiscHerniation() && activeLocs.contains(ProtrusionLocation.BROAD_BASED);
      built.add(
          Zone.rect(
              "disc:prot",
              new Rectangle(axX + 4, 83, 46, 19),
              "Prot",
              level.protrusion(),
              BLUE,
              () -> activeControls.toggle('P'),
              () -> activeControls.set('P', false),
              null));
      built.add(
          Zone.rect(
              "disc:extr",
              new Rectangle(axX + 54, 83, 46, 19),
              "Extr",
              level.extrusion(),
              ROSE,
              () -> activeControls.toggle('E'),
              () -> activeControls.set('E', false),
              null));
      built.add(
          Zone.rect(
              "disc:loc:BROAD_BASED",
              new Rectangle(axX + 104, 83, 50, 19),
              "Broad",
              broadOn,
              herniationColor,
              () -> clickDiscSector(activeControls, ProtrusionLocation.BROAD_BASED, false),
              () -> clickDiscSector(activeControls, ProtrusionLocation.BROAD_BASED, true),
              null));
      built.add(
          Zone.rect(
              "disc:fiss",
              new Rectangle(axX + 158, 83, 48, 19),
              "Fiss",
              level.annularFissure(),
              TEAL,
              () -> activeControls.toggle('A'),
              () -> activeControls.set('A', false),
              null));
      built.add(
          Zone.rect(
              "disc:lipo",
              new Rectangle(axX + 210, 83, 48, 19),
              "Lipo",
              level.ventralEpiduralLipomatosis(),
              PURPLE,
              () -> activeControls.toggle('V'),
              () -> activeControls.set('V', false),
              null));

      // 4. Stenosis axial ring: R Foramen (left), Canal (center), L Foramen (right) (y: 108..172)
      Severity rFor = level.rightForaminalSeverity();
      Severity canal = level.spinalCanalSeverity();
      Severity lFor = level.leftForaminalSeverity();

      built.add(
          Zone.shape(
              "sten:rfor",
              new RoundRectangle2D.Double(axX + 6, 114, 68, 52, 22, 22),
              stenosisLabel("R For", rFor),
              rFor != Severity.NONE,
              severityColor(rFor),
              () -> stepSeverity(activeControls, 'R', rFor, 1, true),
              () -> stepSeverity(activeControls, 'R', rFor, -1, false),
              delta -> stepSeverity(activeControls, 'R', rFor, delta, false)));

      built.add(
          Zone.shape(
              "sten:canal",
              new Ellipse2D.Double(axX + 82, 109, 98, 62),
              stenosisLabel("CANAL", canal),
              canal != Severity.NONE,
              severityColor(canal),
              () -> stepSeverity(activeControls, 'C', canal, 1, true),
              () -> stepSeverity(activeControls, 'C', canal, -1, false),
              delta -> stepSeverity(activeControls, 'C', canal, delta, false)));

      built.add(
          Zone.shape(
              "sten:lfor",
              new RoundRectangle2D.Double(axX + 188, 114, 68, 52, 22, 22),
              stenosisLabel("L For", lFor),
              lFor != Severity.NONE,
              severityColor(lFor),
              () -> stepSeverity(activeControls, 'L', lFor, 1, true),
              () -> stepSeverity(activeControls, 'L', lFor, -1, false),
              delta -> stepSeverity(activeControls, 'L', lFor, delta, false)));

      // Bilateral foramina bridge pill (y: 175..194)
      boolean bilatForOn = rFor != Severity.NONE && rFor == lFor;
      built.add(
          Zone.rect(
              "sten:bfor",
              new Rectangle(axX + 76, 175, 110, 19),
              bilatForOn ? "Both For: " + severityName(rFor) : "Both Foramina",
              bilatForOn,
              severityColor(bilatForOn ? rFor : Severity.NONE),
              () -> stepBilateralForamina(activeControls, rFor, lFor, 1, true),
              () -> stepBilateralForamina(activeControls, rFor, lFor, -1, false),
              delta -> stepBilateralForamina(activeControls, rFor, lFor, delta, false)));

      // 5. Posterior elements row: Facets (left) & Unco / Lig F (right) (y: 201..221)
      Laterality facet = level.facetArthrosis();
      Laterality posterior = level.posteriorElementHypertrophy();
      addLateralityZones(built, "facet", axX + 4, 201, facet, activeControls, 'F');
      addLateralityZones(built, "post", axX + 136, 201, posterior, activeControls, 'H');

      // 6. Listhesis row (y: 227..247)
      ListhesisDirection listDir =
          listhesis == null ? ListhesisDirection.NONE : listhesis.direction();
      built.add(
          Zone.rect(
              "list:antero",
              new Rectangle(axX + 64, 227, 92, 20),
              "Anterolisthesis",
              listDir == ListhesisDirection.ANTEROLISTHESIS,
              PURPLE,
              () ->
                  activeControls.setListhesis(
                      listDir == ListhesisDirection.ANTEROLISTHESIS
                          ? ListhesisDirection.NONE
                          : ListhesisDirection.ANTEROLISTHESIS),
              () -> activeControls.setListhesis(ListhesisDirection.NONE),
              null));
      built.add(
          Zone.rect(
              "list:retro",
              new Rectangle(axX + 162, 227, 94, 20),
              "Retrolisthesis",
              listDir == ListhesisDirection.RETROLISTHESIS,
              PURPLE,
              () ->
                  activeControls.setListhesis(
                      listDir == ListhesisDirection.RETROLISTHESIS
                          ? ListhesisDirection.NONE
                          : ListhesisDirection.RETROLISTHESIS),
              () -> activeControls.setListhesis(ListhesisDirection.NONE),
              null));

      // 7. Footer actions (y: 260..282)
      built.add(
          Zone.rect(
              "act:text",
              new Rectangle(260, 260, 42, 22),
              "Text",
              !level.freeText().isBlank(),
              BLUE,
              activeControls::editText,
              null,
              null));
      built.add(
          Zone.rect(
              "act:clear",
              new Rectangle(306, 260, 40, 22),
              "Clr",
              false,
              ORANGE,
              activeControls::clear,
              null,
              null));
      built.add(
          Zone.rect(
              "act:add",
              new Rectangle(350, 260, 54, 22),
              "Add",
              hasAnyFindings(selection),
              BLUE,
              form::submitFromKeyboard,
              null,
              null));
    }

    zones = List.copyOf(built);
    version++;
  }

  private void addLateralityZones(
      List<Zone> built,
      String prefix,
      int x,
      int y,
      Laterality current,
      LevelControls controls,
      char target) {
    int bx = x + 36;
    built.add(
        Zone.rect(
            prefix + ":R",
            new Rectangle(bx, y, 27, 20),
            "R",
            current == Laterality.RIGHT || current == Laterality.BILATERAL,
            BLUE,
            () -> toggleSide(controls, target, current, Laterality.RIGHT),
            () -> controls.setLaterality(target, '0'),
            null));
    built.add(
        Zone.rect(
            prefix + ":B",
            new Rectangle(bx + 29, y, 27, 20),
            "B",
            current == Laterality.BILATERAL,
            BLUE,
            () -> controls.setLaterality(target, current == Laterality.BILATERAL ? '0' : 'B'),
            () -> controls.setLaterality(target, '0'),
            null));
    built.add(
        Zone.rect(
            prefix + ":L",
            new Rectangle(bx + 58, y, 27, 20),
            "L",
            current == Laterality.LEFT || current == Laterality.BILATERAL,
            BLUE,
            () -> toggleSide(controls, target, current, Laterality.LEFT),
            () -> controls.setLaterality(target, '0'),
            null));
  }

  private static void toggleSide(
      LevelControls controls, char target, Laterality current, Laterality clicked) {
    Laterality other = clicked == Laterality.RIGHT ? Laterality.LEFT : Laterality.RIGHT;
    if (current == Laterality.NONE) controls.setLaterality(target, lateralityCode(clicked));
    else if (current == clicked) controls.setLaterality(target, '0');
    else if (current == other) controls.setLaterality(target, 'B');
    else controls.setLaterality(target, lateralityCode(other));
  }

  private static char lateralityCode(Laterality laterality) {
    return switch (laterality) {
      case RIGHT -> 'R';
      case LEFT -> 'L';
      case BILATERAL -> 'B';
      case NONE -> '0';
    };
  }

  private static void clickDiscSector(
      LevelControls controls, ProtrusionLocation location, boolean extrusion) {
    LevelSelection current = controls.selection();
    boolean wantsExtrusion = extrusion;
    boolean alreadySameKind = wantsExtrusion ? current.extrusion() : current.protrusion();
    if (!current.hasDiscHerniation()) {
      controls.set(wantsExtrusion ? 'E' : 'P', true);
      controls.setDiscLocations(EnumSet.of(location));
      return;
    }
    List<ProtrusionLocation> existing =
        current.protrusion() ? current.protrusionLocations() : current.extrusionLocations();
    if (!alreadySameKind && wantsExtrusion) {
      controls.set('P', false);
      controls.set('E', true);
      Set<ProtrusionLocation> next =
          existing.isEmpty() ? EnumSet.noneOf(ProtrusionLocation.class) : EnumSet.copyOf(existing);
      next.add(location);
      controls.setDiscLocations(next);
      return;
    }
    Set<ProtrusionLocation> next =
        existing.isEmpty() ? EnumSet.noneOf(ProtrusionLocation.class) : EnumSet.copyOf(existing);
    if (!next.remove(location)) {
      next.add(location);
      controls.setDiscLocations(next);
    } else if (next.isEmpty()) {
      controls.set(current.extrusion() ? 'E' : 'P', false);
    } else {
      controls.setDiscLocations(next);
    }
  }

  private static void stepSeverity(
      LevelControls controls, char target, Severity current, int delta, boolean wrap) {
    int currentIdx = severityIndex(current);
    int nextIdx;
    if (wrap) {
      nextIdx = (currentIdx + delta) % 4;
      if (nextIdx < 0) nextIdx += 4;
    } else {
      nextIdx = clamp(currentIdx + delta, 0, 3);
    }
    controls.setSeverity(target, nextIdx);
  }

  private static void stepBilateralForamina(
      LevelControls controls, Severity right, Severity left, int delta, boolean wrap) {
    int base =
        right == left ? severityIndex(right) : Math.max(severityIndex(right), severityIndex(left));
    int nextIdx;
    if (wrap) {
      nextIdx = (base + delta) % 4;
      if (nextIdx < 0) nextIdx += 4;
    } else {
      nextIdx = clamp(base + delta, 0, 3);
    }
    controls.setSeverity('L', nextIdx);
    controls.setSeverity('R', nextIdx);
  }

  private void stepScoliosis(AlignmentFinding direction, int delta, boolean wrap) {
    AlignmentFinding current = form.lumbarScoliosis();
    int currentIdx = current == direction ? severityIndex(form.lumbarScoliosisSeverity()) : 0;
    int nextIdx;
    if (wrap) {
      nextIdx = (currentIdx + delta) % 4;
      if (nextIdx < 0) nextIdx += 4;
    } else {
      nextIdx = clamp(currentIdx + delta, 0, 3);
    }
    if (nextIdx == 0) {
      form.setLumbarScoliosis(AlignmentFinding.NONE, Severity.NONE);
    } else {
      form.setLumbarScoliosis(direction, SEVERITIES.get(nextIdx - 1));
    }
  }

  private static int severityIndex(Severity severity) {
    return switch (severity) {
      case NONE -> 0;
      case MILD -> 1;
      case MODERATE -> 2;
      case SEVERE -> 3;
    };
  }

  private static String severityDigit(Severity severity) {
    return switch (severity) {
      case MILD -> "1";
      case MODERATE -> "2";
      case SEVERE -> "3";
      case NONE -> "";
    };
  }

  private static String severityName(Severity severity) {
    return switch (severity) {
      case MILD -> "Mild";
      case MODERATE -> "Mod";
      case SEVERE -> "Sev";
      case NONE -> "";
    };
  }

  private static String stenosisLabel(String name, Severity severity) {
    return severity == Severity.NONE ? name : name + "\n" + severityName(severity);
  }

  private static Color severityColor(Severity severity) {
    return switch (severity) {
      case MILD -> AMBER;
      case MODERATE -> ORANGE;
      case SEVERE -> RED;
      case NONE -> BLUE;
    };
  }

  private static String shortSectorLabel(ProtrusionLocation location) {
    return switch (location) {
      case RIGHT_FORAMINAL -> "RFor";
      case RIGHT_SUBARTICULAR -> "RSub";
      case RIGHT_CENTRAL -> "RCen";
      case CENTRAL -> "Cen";
      case LEFT_CENTRAL -> "LCen";
      case LEFT_SUBARTICULAR -> "LSub";
      case LEFT_FORAMINAL -> "LFor";
      case BROAD_BASED -> "Broad";
    };
  }

  private static boolean hasAnyFindings(Selection selection) {
    return !SpineFindingBuilder.generateKeyed(selection).isEmpty();
  }

  /** Package-private test helper for zone geometry lookup. */
  Rectangle zoneBounds(String id) {
    return zones.stream()
        .filter(z -> z.id.equals(id))
        .findFirst()
        .map(z -> z.shape.getBounds())
        .orElse(null);
  }

  /** Package-private test helper for dispatching a click at HUD coordinates. */
  boolean clickAt(Point point, boolean rightClick) {
    Zone zone = zoneAt(point);
    if (zone == null) return false;
    Runnable action = rightClick ? zone.secondaryAction : zone.primaryAction;
    if (action == null) return false;
    action.run();
    bumpFlash();
    rebuildZones();
    refresh();
    return true;
  }

  /** Package-private test helper for dispatching a wheel delta (-1 = up/increase, +1 = down/decrease). */
  boolean wheelAt(Point point, int wheelRotation) {
    Zone zone = zoneAt(point);
    if (zone == null || zone.wheelAction == null || wheelRotation == 0) return false;
    int step = wheelRotation < 0 ? 1 : -1;
    if (zone.id.startsWith("level:")) step = wheelRotation > 0 ? 1 : -1;
    zone.wheelAction.accept(step);
    bumpFlash();
    rebuildZones();
    refresh();
    return true;
  }

  private Zone zoneAt(Point point) {
    if (collapsed) return null;
    for (int i = zones.size() - 1; i >= 0; i--) {
      if (zones.get(i).shape.contains(point)) return zones.get(i);
    }
    return null;
  }

  // -----------------------------------------------------------------------------------------------
  // Rendering

  @Override
  protected void paintComponent(Graphics graphics) {
    if (form == null || getWidth() <= 0 || getHeight() <= 0) return;
    Graphics2D g = (Graphics2D) graphics.create();
    try {
      Look look =
          new Look(
              getWidth(),
              getHeight(),
              g.getTransform().getScaleX(),
              collapsed,
              hoveredZoneId,
              version);
      if (!look.equals(cachedLook)) {
        cache = render(look);
        cachedLook = look;
      }
      g.setComposite(AlphaComposite.SrcOver.derive(currentAlpha()));
      g.drawImage(cache, 0, 0, getWidth(), getHeight(), null);
    } finally {
      g.dispose();
    }
  }

  private BufferedImage render(Look look) {
    BufferedImage image =
        new BufferedImage(
            Math.max(1, (int) Math.ceil(look.width() * look.scale())),
            Math.max(1, (int) Math.ceil(look.height() * look.scale())),
            BufferedImage.TYPE_INT_ARGB_PRE);
    Graphics2D g = image.createGraphics();
    try {
      double sx = (look.width() / (double) HUD_WIDTH) * look.scale();
      double logicalH = look.collapsed() ? HEADER_HEIGHT : HUD_HEIGHT;
      double sy = (look.height() / logicalH) * look.scale();
      g.scale(sx, sy);
      g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
      g.setRenderingHint(
          RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);

      int h = look.collapsed() ? HEADER_HEIGHT : HUD_HEIGHT;
      g.setColor(BG_ACTIVE);
      g.fillRoundRect(0, 0, HUD_WIDTH, h, 11, 11);
      g.setColor(new Color(96, 165, 250, 120));
      g.drawRoundRect(0, 0, HUD_WIDTH - 1, h - 1, 11, 11);

      paintHeader(g, HUD_WIDTH);
      if (!look.collapsed()) {
        paintChrome(g, HUD_WIDTH);
        paintZones(g);
        paintSagittalDecorations(g);
        paintFooterSummary(g);
      }
    } finally {
      g.dispose();
    }
    return image;
  }

  private void paintHeader(Graphics2D g, int width) {
    g.setColor(new Color(255, 255, 255, 16));
    g.fillRoundRect(1, 1, width - 2, HEADER_HEIGHT - 1, 10, 10);
    g.setFont(bold);
    g.setColor(TEXT);
    String title = form.region() == SpineRegion.CERVICAL ? "Cervical Anatomy" : "Lumbar Anatomy";
    g.drawString(title, 10, 15);
    FontMetrics boldFm = g.getFontMetrics();
    g.setColor(new Color(96, 165, 250));
    g.drawString("· " + activeLevel, 16 + boldFm.stringWidth(title), 15);

    g.setFont(small);
    g.setColor(DIM);
    String hint = collapsed ? "F13 / +" : "L+ R− Wheel · F13   −";
    FontMetrics fm = g.getFontMetrics();
    g.drawString(hint, width - 10 - fm.stringWidth(hint), 14);
  }

  private void paintChrome(Graphics2D g, int width) {
    g.setColor(PANEL_BORDER);
    g.drawLine(138, HEADER_HEIGHT + 4, 138, 252);
    g.drawLine(8, 254, width - 8, 254);

    // Subtle axial anatomical reference silhouette behind the axial zones
    g.setColor(PANEL_FILL);
    g.fill(new Ellipse2D.Double(154, 34, 238, 164));
    g.setColor(new Color(255, 255, 255, 24));
    g.draw(new Ellipse2D.Double(154, 34, 238, 164));

    // Radiology orientation markers: Patient Right on left, Patient Left on right
    g.setFont(tiny);
    g.setColor(DIM);
    g.drawString("R", 146, 39);
    g.drawString("L", 394, 39);

    // Posterior labels
    g.setFont(small);
    g.setColor(DIM);
    g.drawString("Facet", 146, 215);
    g.drawString(form.region() == SpineRegion.CERVICAL ? "Unco" : "Lig F", 278, 215);
    g.drawString("Listhesis", 146, 241);
  }

  private void paintZones(Graphics2D g) {
    for (Zone zone : zones) {
      if (zone.id.startsWith("level:")) continue;
      boolean hovered = zone.id.equals(hoveredZoneId);
      Color accent = zone.accent;
      Color fill =
          zone.selected
              ? new Color(accent.getRed(), accent.getGreen(), accent.getBlue(), hovered ? 215 : 175)
              : hovered ? CHIP_HOVER : CHIP_FILL;
      Color border =
          zone.selected
              ? accent.brighter()
              : hovered ? new Color(255, 255, 255, 120) : CHIP_BORDER;

      g.setColor(fill);
      g.fill(zone.shape);
      g.setColor(border);
      g.setStroke(new BasicStroke(zone.selected ? 1.4f : 1f));
      g.draw(zone.shape);
      g.setStroke(new BasicStroke(1f));

      Rectangle r = zone.shape.getBounds();
      String[] lines = zone.label.split("\n");
      if (lines.length == 1) {
        g.setFont(zone.selected || zone.id.startsWith("act:") ? bold : small);
        g.setColor(zone.selected ? Color.WHITE : TEXT);
        FontMetrics fm = g.getFontMetrics();
        int tx = r.x + (r.width - fm.stringWidth(lines[0])) / 2;
        int ty = r.y + (r.height + fm.getAscent() - fm.getDescent()) / 2;
        g.drawString(lines[0], tx, ty);
      } else {
        g.setFont(bold);
        g.setColor(Color.WHITE);
        FontMetrics fm = g.getFontMetrics();
        int lineH = fm.getHeight() - 1;
        int startY = r.y + (r.height - lineH * lines.length) / 2 + fm.getAscent();
        for (int i = 0; i < lines.length; i++) {
          g.setFont(i == 0 ? bold : small);
          FontMetrics lfm = g.getFontMetrics();
          int tx = r.x + (r.width - lfm.stringWidth(lines[i])) / 2;
          g.drawString(lines[i], tx, startY + i * lineH);
        }
      }
    }
  }

  private void paintSagittalDecorations(Graphics2D g) {
    if (form == null) return;
    for (Zone zone : zones) {
      if (!zone.id.startsWith("level:")) continue;
      String lvlName = zone.label;
      LevelControls controls = form.level(lvlName);
      if (controls == null) continue;
      LevelSelection level = controls.selection();
      ListhesisSelection listhesis = controls.listhesisSelection();
      Rectangle r = zone.shape.getBounds();
      boolean selected = zone.selected;
      boolean hovered = zone.id.equals(hoveredZoneId);

      if (selected) {
        g.setColor(new Color(BLUE.getRed(), BLUE.getGreen(), BLUE.getBlue(), 82));
        g.fillRoundRect(r.x, r.y, r.width, r.height, 6, 6);
        g.setColor(BLUE);
        g.fillRoundRect(r.x, r.y + 3, 3, r.height - 6, 2, 2);
      } else if (hovered) {
        g.setColor(CHIP_HOVER);
        g.fillRoundRect(r.x, r.y, r.width, r.height, 6, 6);
      } else {
        g.setColor(PANEL_FILL);
        g.fillRoundRect(r.x, r.y, r.width, r.height, 6, 6);
      }

      int slipX =
          listhesis == null
              ? 0
              : listhesis.direction() == ListhesisDirection.ANTEROLISTHESIS ? -3 : 3;
      int vx = r.x + 10;
      g.setColor(listhesis != null ? PURPLE : new Color(180, 195, 215, selected ? 200 : 120));
      g.fillRoundRect(vx + slipX, r.y + 4, 14, 10, 3, 3);
      boolean discHot = level.bulge() || level.hasDiscHerniation();
      g.setColor(
          level.extrusion()
              ? ROSE
              : level.protrusion()
                  ? BLUE
                  : discHot ? CYAN : new Color(100, 116, 139, 130));
      g.fillRoundRect(vx + 1, r.y + 16, 12, 6, 3, 3);

      g.setFont(selected ? bold : font);
      g.setColor(selected ? Color.WHITE : TEXT);
      g.drawString(lvlName, r.x + 30, r.y + 13);

      int pipX = r.x + 30;
      int pipY = r.y + 18;
      if (discHot || level.annularFissure()) {
        drawPip(g, pipX, pipY, level.extrusion() ? ROSE : level.protrusion() ? BLUE : CYAN);
        pipX += 8;
      }
      Severity worstStenosis =
          maxSeverity(
              level.spinalCanalSeverity(),
              maxSeverity(level.leftForaminalSeverity(), level.rightForaminalSeverity()));
      if (worstStenosis != Severity.NONE) {
        drawPip(g, pipX, pipY, severityColor(worstStenosis));
        pipX += 8;
      }
      if (level.facetArthrosis() != Laterality.NONE
          || level.posteriorElementHypertrophy() != Laterality.NONE) {
        drawPip(g, pipX, pipY, TEAL);
        pipX += 8;
      }
      if (listhesis != null) {
        drawPip(g, pipX, pipY, PURPLE);
      }
    }
  }

  private static void drawPip(Graphics2D g, int x, int y, Color color) {
    g.setColor(color);
    g.fillOval(x, y, 5, 5);
  }

  private static Severity maxSeverity(Severity a, Severity b) {
    return severityIndex(a) >= severityIndex(b) ? a : b;
  }

  private void paintFooterSummary(Graphics2D g) {
    LevelControls controls = form.level(activeLevel);
    String summary =
        controls == null
            ? ""
            : SpineHudModel.levelSummary(
                controls.selection(), controls.listhesisSelection(), form.region());
    g.setFont(small);
    FontMetrics fm = g.getFontMetrics();
    String line =
        summary.isBlank()
            ? activeLevel + ": normal (click zones to add)"
            : activeLevel + ": " + summary;
    g.setColor(summary.isBlank() ? DIM : TEXT);
    g.drawString(ellipsize(line, 246, fm), 10, 275);
  }

  private static String ellipsize(String text, int width, FontMetrics fm) {
    if (fm.stringWidth(text) <= width) return text;
    String cut = text;
    while (!cut.isEmpty() && fm.stringWidth(cut + "…") > width) {
      cut = cut.substring(0, cut.length() - 1);
    }
    return cut + "…";
  }

  private static Point savedOffset() {
    var prefs = GuiUtils.getUICore().getLocalPersistence();
    String saved = prefs.getProperty(POSITION_KEY, "");
    if (saved.isBlank()) saved = prefs.getProperty(LEGACY_POSITION_KEY, "");
    String[] parts = saved.split(",");
    try {
      if (parts.length == 2) {
        return new Point(Integer.parseInt(parts[0].strip()), Integer.parseInt(parts[1].strip()));
      }
    } catch (NumberFormatException ignored) {
      // Fall back to default position.
    }
    return new Point(MARGIN, MARGIN);
  }

  private static int clamp(int value, int min, int max) {
    return Math.max(min, Math.min(max, value));
  }

  private record Look(
      int width,
      int height,
      double scale,
      boolean collapsed,
      String hoveredZoneId,
      long version) {}

  private record Zone(
      String id,
      Shape shape,
      String label,
      boolean selected,
      Color accent,
      Runnable primaryAction,
      Runnable secondaryAction,
      java.util.function.IntConsumer wheelAction) {

    static Zone rect(
        String id,
        Rectangle rect,
        String label,
        boolean selected,
        Color accent,
        Runnable primary,
        Runnable secondary,
        java.util.function.IntConsumer wheel) {
      return new Zone(
          id,
          new RoundRectangle2D.Double(rect.x, rect.y, rect.width, rect.height, 7, 7),
          label,
          selected,
          accent,
          primary,
          secondary,
          wheel);
    }

    static Zone shape(
        String id,
        Shape shape,
        String label,
        boolean selected,
        Color accent,
        Runnable primary,
        Runnable secondary,
        java.util.function.IntConsumer wheel) {
      return new Zone(id, shape, label, selected, accent, primary, secondary, wheel);
    }
  }

  private final class Mouse extends MouseAdapter {
    @Override
    public void mouseEntered(MouseEvent event) {
      hover = true;
      alpha = 1f;
      fadeTimer.stop();
      updateHover(toLogical(event.getPoint()));
      repaint();
    }

    @Override
    public void mouseExited(MouseEvent event) {
      if (dragStart != null || spondylosisDragTarget != null) return;
      hover = false;
      hoveredZoneId = null;
      startFade(0);
    }

    @Override
    public void mouseMoved(MouseEvent event) {
      if (!hover) {
        hover = true;
        alpha = 1f;
        fadeTimer.stop();
        repaint();
      }
      updateHover(toLogical(event.getPoint()));
    }

    @Override
    public void mousePressed(MouseEvent event) {
      hover = true;
      alpha = 1f;
      fadeTimer.stop();
      Point logical = toLogical(event.getPoint());
      if (logical.y < HEADER_HEIGHT) {
        if (SwingUtilities.isLeftMouseButton(event)) {
          if (logical.x > HUD_WIDTH - 26) {
            collapsed = !collapsed;
            refresh();
          } else {
            dragStart = event.getPoint();
          }
        }
        event.consume();
        return;
      }
      boolean rightClick = SwingUtilities.isRightMouseButton(event);
      boolean leftClick = SwingUtilities.isLeftMouseButton(event);
      if (!leftClick && !rightClick) return;
      Zone zone = zoneAt(logical);
      if (zone != null) {
        if (leftClick && zone.id.startsWith("spond:") && !zone.id.equals("spond:all")) {
          String lvl = zone.id.substring("spond:".length());
          boolean nextState = !form.spondylosisLevels().contains(lvl);
          spondylosisDragTarget = nextState;
          form.setSpondylosisAt(lvl, nextState);
          bumpFlash();
          rebuildZones();
          refresh();
        } else {
          clickAt(logical, rightClick);
        }
      }
      event.consume();
    }

    @Override
    public void mouseDragged(MouseEvent event) {
      if (dragStart != null && canvas != null) {
        offset =
            new Point(
                clamp(
                    getX() + event.getX() - dragStart.x,
                    0,
                    Math.max(0, canvas.getWidth() - getWidth())),
                clamp(
                    getY() + event.getY() - dragStart.y,
                    0,
                    Math.max(0, canvas.getHeight() - DISPLAY_HEADER)));
        place();
        canvas.repaint();
        event.consume();
        return;
      }
      if (spondylosisDragTarget != null) {
        Zone zone = zoneAt(toLogical(event.getPoint()));
        if (zone != null && zone.id.startsWith("spond:") && !zone.id.equals("spond:all")) {
          String lvl = zone.id.substring("spond:".length());
          form.setSpondylosisAt(lvl, spondylosisDragTarget);
          bumpFlash();
          rebuildZones();
          refresh();
        }
        event.consume();
      }
    }

    @Override
    public void mouseReleased(MouseEvent event) {
      spondylosisDragTarget = null;
      if (dragStart == null) return;
      dragStart = null;
      GuiUtils.getUICore()
          .getLocalPersistence()
          .setProperty(POSITION_KEY, offset.x + "," + offset.y);
      if (!contains(event.getPoint())) {
        hover = false;
        hoveredZoneId = null;
        startFade(0);
      }
      event.consume();
    }

    @Override
    public void mouseWheelMoved(MouseWheelEvent event) {
      if (collapsed) return;
      int rot = event.getWheelRotation();
      if (rot != 0) wheelAt(toLogical(event.getPoint()), rot);
      event.consume();
    }

    private void updateHover(Point point) {
      Zone zone = zoneAt(point);
      String next = zone == null ? null : zone.id;
      if (!Objects.equals(hoveredZoneId, next)) {
        hoveredZoneId = next;
        repaint();
      }
    }
  }
}
