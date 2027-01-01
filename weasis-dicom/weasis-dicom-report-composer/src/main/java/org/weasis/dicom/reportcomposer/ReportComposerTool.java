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

import bibliothek.gui.dock.common.CLocation;
import bibliothek.gui.dock.common.mode.ExtendedMode;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.formdev.flatlaf.util.SystemFileChooser;
import java.awt.AWTEvent;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Desktop;
import java.awt.Dimension;
import java.awt.EventQueue;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GraphicsConfiguration;
import java.awt.GraphicsDevice;
import java.awt.GraphicsEnvironment;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.MouseInfo;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.Toolkit;
import java.awt.Window;
import java.awt.datatransfer.StringSelection;
import java.awt.event.AWTEventListener;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseEvent;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import javax.swing.AbstractAction;
import javax.swing.Action;
import javax.swing.BorderFactory;
import javax.swing.DefaultListCellRenderer;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.JToggleButton;
import javax.swing.ListSelectionModel;
import javax.swing.Scrollable;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.Timer;
import javax.swing.border.TitledBorder;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import org.dcm4che3.data.Tag;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.weasis.core.api.gui.Insertable;
import org.weasis.core.api.gui.util.AppProperties;
import org.weasis.core.api.gui.util.GuiExecutor;
import org.weasis.core.api.gui.util.GuiUtils;
import org.weasis.core.api.gui.util.ShortcutManager;
import org.weasis.core.api.media.data.MediaSeries;
import org.weasis.core.api.media.data.TagW;
import org.weasis.core.api.service.WProperties;
import org.weasis.core.api.util.ResourceUtil;
import org.weasis.core.api.util.ResourceUtil.ActionIcon;
import org.weasis.core.api.util.ResourceUtil.OtherIcon;
import org.weasis.core.ui.docking.PluginTool;
import org.weasis.core.ui.editor.ExternalDisplay;
import org.weasis.core.ui.editor.SeriesViewerEvent;
import org.weasis.core.ui.editor.SeriesViewerEvent.EVENT;
import org.weasis.core.ui.editor.SeriesViewerListener;
import org.weasis.core.ui.editor.image.DefaultView2d;
import org.weasis.core.ui.editor.image.ViewerKeyFallback;
import org.weasis.core.ui.recorder.InteractionRecorder;
import org.weasis.dicom.codec.DicomImageElement;
import org.weasis.dicom.explorer.DicomModel;
import org.weasis.dicom.explorer.HangingProtocols.OpeningViewer;
import org.weasis.dicom.explorer.LoadLocalDicom;
import org.weasis.dicom.explorer.LocalImportDirectory;
import org.weasis.dicom.explorer.PluginOpeningStrategy;
import org.weasis.dicom.explorer.main.DicomExplorer;
import org.weasis.dicom.reportcomposer.ArrowAnnotationDialog.AnnotationResult;
import org.weasis.dicom.reportcomposer.CasePacketExporter.ExportResult;
import org.weasis.dicom.reportcomposer.DicomContextReader.Selection;
import org.weasis.dicom.reportcomposer.DicomContextReader.ViewportCanvas;
import org.weasis.dicom.reportcomposer.MriFindingCatalog.ExamTemplate;
import org.weasis.dicom.reportcomposer.MriFindingCatalog.FindingChoice;
import org.weasis.dicom.reportcomposer.MriFindingCatalog.GeneratedFinding;
import org.weasis.dicom.reportcomposer.SpineFindingBuilder.SpineRegion;
import org.weasis.dicom.reportcomposer.TranscriptionDestination.Destination;

public class ReportComposerTool extends PluginTool implements SeriesViewerListener {
  public static final String BUTTON_NAME = "Report Composer";
  private static final Logger LOGGER = LoggerFactory.getLogger(ReportComposerTool.class);
  private static final String CAPTURE_DISCARDED_MESSAGE =
      "A key image captured while the study was loading was discarded because the active study"
          + " changed. Nothing was added to the draft; capture it again.";

  private static final String OUTPUT_DIRECTORY_KEY = "report.composer.output.directory";
  private static final Path AI_PACKET_ROOT =
      AppProperties.WEASIS_PATH.resolve("data/report-composer/ai-packets");
  private static final int AI_REPORT_BUTTONS = 4;
  private static final String VIEW_LAYOUT_KEY = "report.composer.view.layout";
  private static final int FIELD_COLUMNS = 28;
  // Studies whose drafts stay in memory for going back and forth; older ones reload from disk.
  private static final int DRAFTS_IN_MEMORY = 8;

  private final RecentDrafts drafts = new RecentDrafts(DRAFTS_IN_MEMORY);
  private final Map<String, ExamTemplate> draftExamTemplates = new LinkedHashMap<>();
  private final Map<String, JsonNode> draftEditorStates = new LinkedHashMap<>();
  private final Map<Component, Boolean> suspendedInputs = new java.util.IdentityHashMap<>();
  private final LocalArchiveSetting localArchive =
      LocalArchiveSetting.load(TrainingCaseStore.defaultRoot());
  private final BackgroundCaseRecorder caseRecorder =
      new BackgroundCaseRecorder(
          new TrainingCaseStore(TrainingCaseStore.defaultRoot(), localArchive));
  private final Timer draftSaveTimer = new Timer(500, event -> persistCurrentDraft());
  private final Timer previewRefreshTimer = new Timer(120, event -> refreshPreview());
  private final JLabel localSaveLabel = new JLabel(idleSaveText());
  private final JCheckBox localArchiveBox = new JCheckBox("Keep local archive");
  private final JCheckBox recordWorkflowBox = new JCheckBox("Record my workflow");
  private final JTextArea shortcutHelp = new JTextArea(SpineFormShortcuts.IDLE_HELP, 4, 0);
  private final StructuredFindingDraftTracker<SpineRegion, SpineFindingBuilder.Selection>
      spineFindingTracker =
          new StructuredFindingDraftTracker<>(
              SpineFindingBuilder.Selection::region, SpineFindingBuilder::generateKeyed);
  private final StructuredFindingDraftTracker<ExamTemplate, ShoulderFindingBuilder.Selection>
      shoulderFindingTracker =
          new StructuredFindingDraftTracker<>(
              selection -> ExamTemplate.SHOULDER, ShoulderFindingBuilder::generateKeyed);
  private final StructuredFindingDraftTracker<ExamTemplate, KneeFindingBuilder.Selection>
      kneeFindingTracker =
          new StructuredFindingDraftTracker<>(
              selection -> ExamTemplate.KNEE, KneeFindingBuilder::generateKeyed);
  private final StructuredFindingDraftTracker<ExamTemplate, BrainFindingBuilder.Selection>
      brainFindingTracker =
          new StructuredFindingDraftTracker<>(
              selection -> ExamTemplate.BRAIN, BrainFindingBuilder::generateKeyed);
  private final StructuredFindingDraftTracker<ExamTemplate, WristFindingBuilder.Selection>
      wristFindingTracker =
          new StructuredFindingDraftTracker<>(
              selection -> ExamTemplate.WRIST, WristFindingBuilder::generateKeyed);
  private final StructuredFindingDraftTracker<ExamTemplate, HandFindingBuilder.Selection>
      handFindingTracker =
          new StructuredFindingDraftTracker<>(
              selection -> ExamTemplate.HAND, HandFindingBuilder::generateKeyed);
  private final StructuredFindingDraftTracker<ExamTemplate, AnkleFindingBuilder.Selection>
      ankleFindingTracker =
          new StructuredFindingDraftTracker<>(
              selection -> ExamTemplate.ANKLE, AnkleFindingBuilder::generateKeyed);
  private final StructuredFindingDraftTracker<ExamTemplate, HipFindingBuilder.Selection>
      hipFindingTracker =
          new StructuredFindingDraftTracker<>(
              selection -> ExamTemplate.HIP, HipFindingBuilder::generateKeyed);
  private final ViewerEventState viewerEventState = new ViewerEventState();
  private final AtomicBoolean studySynchronizationQueued = new AtomicBoolean();
  private final AtomicBoolean studySynchronizationRequested = new AtomicBoolean();
  private final CasePacketExporter packetExporter = new CasePacketExporter();
  private static final AstraImageHistory IMAGE_HISTORY = new AstraImageHistory();
  private final ReportInstructionHistory instructionHistory = new ReportInstructionHistory();
  private final AstraNavigation astraNavigation = new AstraNavigation(this::reviewSelection);
  private final AstraReviewPanel aiReview =
      new AstraReviewPanel(instructionHistory, this::scheduleDraftSave, this::applyReview);
  private ComposerViewLayout views;
  private final JScrollPane composeScrollPane = new JScrollPane();
  private final StudyScrollPosition composeScrollPosition =
      new StudyScrollPosition(composeScrollPane);
  private final JLabel patientLabel = new JLabel("No active DICOM study");
  private final JLabel examLabel = new JLabel("Select an image to begin");
  private final JLabel accessionLabel = new JLabel(" ");
  private final JButton popOutButton =
      new JButton("Pop Out", ResourceUtil.getIcon(ActionIcon.OPEN_EXTERNAL));
  private final JComboBox<ExamTemplate> examCombo = new JComboBox<>();
  private final JComboBox<String> categoryCombo = new JComboBox<>();
  private final JComboBox<String> structureCombo = new JComboBox<>();
  private final JComboBox<FindingChoice> findingCombo = new JComboBox<>();
  private final Map<SpineRegion, SpineFormPanel> spineForms = new EnumMap<>(SpineRegion.class);
  private final ShoulderFormPanel shoulderForm = new ShoulderFormPanel();
  // The viewport HUD is archived: off unless started with -Dweasis.reportcomposer.formHud=true.
  private static final boolean FORM_HUD_ENABLED =
      Boolean.getBoolean("weasis.reportcomposer.formHud");
  private final FormHud formHud = new FormHud();
  private final Map<SpineRegion, SpineHudModel> spineHudModels = new EnumMap<>(SpineRegion.class);
  private final ShoulderHudModel shoulderHudModel = new ShoulderHudModel(shoulderForm);
  private final KneeFormPanel kneeForm = new KneeFormPanel();
  private final BrainFormPanel brainForm = new BrainFormPanel();
  private final WristFormPanel wristForm = new WristFormPanel();
  private final HandFormPanel handForm = new HandFormPanel();
  private final AnkleFormPanel ankleForm = new AnkleFormPanel();
  private final HipFormPanel hipForm = new HipFormPanel();
  private final JTextArea reportInstructions = textArea(4);
  private final QuickPhraseBar reportQuickPhrases = new QuickPhraseBar(reportInstructions);
  private final LumbarLevelPanel lumbarLevels = new LumbarLevelPanel(this::activeSelection);
  private final JTextArea findingText = textArea(3);
  private final JTextArea impressionText = textArea(2);
  private final JCheckBox includeInImpression = new JCheckBox("Include in impression", true);
  private final JButton saveFindingButton = new JButton("Add");
  private final JButton cancelEditButton = new JButton("Cancel Edit");
  private final JButton backToStructuredFormButton = new JButton("Structured Form");
  private final DefaultListModel<FindingEntry> findingModel = new DefaultListModel<>();
  private final JList<FindingEntry> findingList = new JList<>(findingModel);
  private final DefaultListModel<KeyImageCapture> keyImageModel = new DefaultListModel<>();
  private final JList<KeyImageCapture> keyImageList = new JList<>(keyImageModel);
  private final JComboBox<CaptureViewport> captureViewportCombo = new JComboBox<>();
  private final JButton captureButton = new JButton("Capture Selected View");
  private final JTextArea keyImageCaption = textArea(2);
  private final JComboBox<FindingLinkChoice> keyImageFinding = new JComboBox<>();
  private final JTextArea previewArea = textArea(24);
  private final JLabel outputFolderLabel = new JLabel("No transcription folder selected");
  private final JLabel statusLabel = new JLabel(" ");
  private final JButton exportButton = new JButton("Export Instruction Packet");
  private final Action astraAction =
      new AbstractAction("Astra MRI…") {
        @Override
        public void actionPerformed(ActionEvent event) {
          prepareAstra();
        }
      };
  private final AstraInboxMonitor inbox = AstraInboxMonitor.SHARED;
  private final Runnable inboxListener = this::inboxChanged;
  private final Map<String, ExamTemplate> inboxTemplates = new LinkedHashMap<>();
  private final AstraQueue astraQueue = AstraQueue.shared(AI_PACKET_ROOT);
  private final Consumer<AstraQueue.Entry> queueListener = this::queueChanged;
  private boolean preparingAstra;
  private final JButton aiPacketButton = new JButton("AI Packet (Dry Run)");
  private final JPanel aiReportsPanel = new JPanel(new FlowLayout(FlowLayout.TRAILING, 4, 3));
  private final AiMarks aiMarks = new AiMarks();
  private final JToggleButton markingButton = new JToggleButton("Mark Findings");
  private final JButton clearRingsButton = new JButton("Clear Rings");
  private AiMarkingMode markingMode;
  private ChordMode chordMode;
  private final Map<Component, ChordGrammar> chordGrammars = new IdentityHashMap<>();
  private final JTextArea chordReference = new JTextArea();
  private final JScrollPane chordReferenceScroll = new JScrollPane(chordReference);
  private final TitledBorder chordReferenceBorder = BorderFactory.createTitledBorder("Chord keys");
  private final JButton openExportButton =
      iconButton(ActionIcon.OPEN_EXTERNAL, "Open exported case folder");
  private final AWTEventListener canvasInteractionListener = this::trackCanvasInteraction;
  private final JButton viewLayoutButton = new JButton();
  private final JButton unexportedButton = new JButton("Not Exported");
  private final ReadTimerLabel readTimer = new ReadTimerLabel(new ReadTimeStore());
  private ComposerNavigationShortcuts navigationShortcuts;

  private ReportDraft currentDraft;
  private String editingFindingId;
  private Path outputDirectory;
  private Path lastChosenOutputDirectory;
  private final TranscriptionDestination transcriptionDestination = new TranscriptionDestination();
  private Path lastExportDirectory;
  private boolean updatingCatalogControls;
  private boolean updatingReportInstructions;
  private boolean structuredFormMode;
  private JPanel genericFindingBuilder;
  private DefaultView2d<DicomImageElement> lastActiveCanvas;
  private DefaultView2d<DicomImageElement> lastInteractedCanvas;
  private boolean canvasInteractionListenerInstalled;
  private boolean captureShortcutPending;
  private boolean nativePopOutInstalled;
  private boolean updatingTrainingState;
  private boolean recordingDraft;
  private boolean updatingGenericInput;
  private boolean pendingGenericInput;
  private boolean updatingFindingLink;
  private boolean updatingKeyImageCaption;
  private boolean exportInProgress;
  private boolean recorderDisposed;
  private String activeStudyKey;
  private CaseContext activeStudyContext;
  private long studyLoadGeneration;
  private long saveGeneration;
  private long draftChangeGeneration;
  private static final String EXPORT_TOAST_OVERLAY = "export-toast";
  private PendingCapture pendingCapture;
  private Timer keyImagePreviewTimer;
  private Timer exportToastTimer;

  public ReportComposerTool() {
    super(BUTTON_NAME, POSITION.EAST, ExtendedMode.NORMALIZED, Insertable.Type.TOOL_EXT, 145);
    dockable.setTitleIcon(ResourceUtil.getIcon(OtherIcon.KEY_IMAGE));
    dockable.setMinimizable(true);
    dockable.setExternalizable(true);
    setDockableWidth(430);
    initializeOutputDirectory();
    buildInterface();
    reportQuickPhrases.installTextMenus(this);
    updateOutputFolderLabel();
    initializeCatalogControls();
    installDraftRecording();
    purgeExpiredDrafts();
    GuiExecutor.execute(this::synchronizeStudy);
  }

  private String idleSaveText() {
    return localArchive.getAsBoolean()
        ? "Local training capture ready"
        : "Drafts stay on this computer for "
            + TrainingCaseStore.UNARCHIVED_RETENTION.toDays()
            + " days";
  }

  private void purgeExpiredDrafts() {
    if (localArchive.getAsBoolean()) return;
    caseRecorder
        .purgeUnarchived()
        .whenComplete(
            (removed, error) -> {
              if (error != null) {
                LOGGER.warn("Expired local drafts were not removed: {}", diagnostic(error));
              } else if (removed > 0) {
                LOGGER.info("Removed {} expired local drafts", removed);
              }
            });
  }

  @Override
  public Component getToolComponent() {
    return this;
  }

  @Override
  public void addNotify() {
    super.addNotify();
    inbox.listen(inboxListener);
    inboxListener.run();
    astraQueue.listen(queueListener);
    refreshAstraButton();
    refreshAiReports();
    navigationShortcuts.install();
    markingMode.install();
    chordMode.install();
    if (!canvasInteractionListenerInstalled) {
      Toolkit.getDefaultToolkit()
          .addAWTEventListener(
              canvasInteractionListener,
              AWTEvent.MOUSE_EVENT_MASK
                  | AWTEvent.MOUSE_WHEEL_EVENT_MASK
                  | AWTEvent.KEY_EVENT_MASK);
      canvasInteractionListenerInstalled = true;
    }
    SwingUtilities.invokeLater(this::installNativePopOutWindow);
    SwingUtilities.invokeLater(this::updateFormHud);
  }

  @Override
  public void removeNotify() {
    inbox.remove(inboxListener);
    astraQueue.remove(queueListener);
    cancelKeyImagePreview();
    formHud.setModel(null);
    navigationShortcuts.uninstall();
    markingMode.uninstall();
    chordMode.uninstall();
    persistCurrentDraft();
    if (canvasInteractionListenerInstalled) {
      Toolkit.getDefaultToolkit().removeAWTEventListener(canvasInteractionListener);
      canvasInteractionListenerInstalled = false;
    }
    super.removeNotify();
  }

  @Override
  public void changingViewContentEvent(SeriesViewerEvent event) {
    EVENT type = event.getEventType();
    if (!EVENT.SELECT.equals(type)
        && !EVENT.SELECT_VIEW.equals(type)
        && !EVENT.LAYOUT.equals(type)) {
      return;
    }

    Optional<DefaultView2d<DicomImageElement>> selectedCanvas =
        DicomContextReader.selectedCanvas(event);
    DefaultView2d<DicomImageElement> canvas = selectedCanvas.orElse(null);
    Object series = canvas == null ? event.getSeries() : canvas.getSeries();
    boolean structureChanged =
        viewerEventState.observe(type, event.getSeriesViewer(), canvas, series);

    // EVENT.SELECT is emitted for every displayed slice. Nothing structural changed, so avoid all
    // DICOM metadata reads and Swing model updates on this hot path.
    if (EVENT.SELECT.equals(type) && !structureChanged && canvas == lastActiveCanvas) {
      return;
    }

    boolean pointerInsideComposer = isPointerInsideComposer();
    AWTEvent currentEvent = EventQueue.getCurrentEvent();
    boolean hoverActivation =
        currentEvent instanceof MouseEvent mouseEvent
            && mouseEvent.getID() == MouseEvent.MOUSE_ENTERED;
    boolean rememberedSelectionChanged = false;
    if (shouldRememberViewerSelection(type, pointerInsideComposer, hoverActivation)
        && canvas != null) {
      rememberedSelectionChanged = lastActiveCanvas != canvas;
      lastActiveCanvas = canvas;
    }
    if (structureChanged || rememberedSelectionChanged) {
      requestStudySynchronization();
    }
  }

  private void requestStudySynchronization() {
    studySynchronizationRequested.set(true);
    if (studySynchronizationQueued.compareAndSet(false, true)) {
      SwingUtilities.invokeLater(this::runQueuedStudySynchronization);
    }
  }

  private void runQueuedStudySynchronization() {
    try {
      do {
        studySynchronizationRequested.set(false);
        synchronizeStudy();
      } while (studySynchronizationRequested.get());
    } finally {
      studySynchronizationQueued.set(false);
      if (studySynchronizationRequested.get()) {
        requestStudySynchronization();
      }
    }
  }

  static boolean shouldRememberViewerSelection(
      EVENT type, boolean pointerInsideComposer, boolean hoverActivation) {
    return EVENT.LAYOUT.equals(type) || (!pointerInsideComposer && !hoverActivation);
  }

  static boolean isDeliberateCanvasMouseEvent(int eventId) {
    return eventId == MouseEvent.MOUSE_PRESSED
        || eventId == MouseEvent.MOUSE_RELEASED
        || eventId == MouseEvent.MOUSE_WHEEL;
  }

  private void trackCanvasInteraction(AWTEvent event) {
    if (keyImagePreviewTimer != null
        && event.getSource() instanceof Component component
        && views.contains(component)
        && ((event instanceof MouseEvent mouse
                && (mouse.getID() == MouseEvent.MOUSE_PRESSED
                    || mouse.getID() == MouseEvent.MOUSE_WHEEL))
            || (event instanceof KeyEvent key && key.getID() == KeyEvent.KEY_PRESSED))) {
      cancelKeyImagePreview();
    }
    if (event instanceof KeyEvent keyEvent && handleCaptureShortcut(keyEvent)) {
      return;
    }
    if (event instanceof MouseEvent mouseEvent
        && isDeliberateCanvasMouseEvent(mouseEvent.getID())) {
      Optional<DefaultView2d<DicomImageElement>> sourceCanvas = Optional.empty();
      if (mouseEvent.getSource() instanceof Component component) {
        sourceCanvas = DicomContextReader.canvasFor(component);
      }
      sourceCanvas
          .or(() -> DicomContextReader.canvasAt(mouseEvent.getLocationOnScreen()))
          .ifPresent(this::noteInteractedCanvas);
    } else if (event instanceof KeyEvent keyEvent
        && keyEvent.getID() == KeyEvent.KEY_RELEASED
        && keyEvent.getSource() instanceof Component component) {
      DicomContextReader.canvasFor(component).ifPresent(this::noteInteractedCanvas);
    }
  }

  /** "Capture Selected View" follows the viewport the reader last worked in. */
  private void noteInteractedCanvas(DefaultView2d<DicomImageElement> canvas) {
    lastInteractedCanvas = canvas;
    for (int index = 0; index < captureViewportCombo.getItemCount(); index++) {
      if (captureViewportCombo.getItemAt(index).canvas() == canvas) {
        if (captureViewportCombo.getSelectedIndex() != index) {
          captureViewportCombo.setSelectedIndex(index);
        }
        return;
      }
    }
  }

  private boolean handleCaptureShortcut(KeyEvent event) {
    if (event.getID() != KeyEvent.KEY_PRESSED
        || event.isConsumed()
        || !(event.getSource() instanceof Component component)
        || DicomContextReader.canvasFor(component).isEmpty()) {
      return false;
    }

    ShortcutManager shortcuts = ShortcutManager.getInstance();
    int viewportNumber;
    if (shortcuts.matches(ShortcutManager.ID_REPORT_COMPOSER_CAPTURE_VIEW_1, event)) {
      viewportNumber = 1;
    } else if (shortcuts.matches(ShortcutManager.ID_REPORT_COMPOSER_CAPTURE_VIEW_2, event)) {
      viewportNumber = 2;
    } else {
      return false;
    }

    event.consume();
    if (!captureShortcutPending) {
      captureShortcutPending = true;
      SwingUtilities.invokeLater(
          () -> {
            try {
              captureKeyImage(viewportNumber);
            } finally {
              captureShortcutPending = false;
            }
          });
    }
    return true;
  }

  private boolean isPointerInsideComposer() {
    var pointer = MouseInfo.getPointerInfo();
    if (pointer == null || !isShowing()) {
      return false;
    }
    Point point = new Point(pointer.getLocation());
    SwingUtilities.convertPointFromScreen(point, this);
    return contains(point);
  }

  private boolean forwardComposerViewerShortcut(KeyEvent event) {
    if (lastActiveCanvas == null || !lastActiveCanvas.isShowing()) return false;
    KeyEvent forwarded =
        new KeyEvent(
            lastActiveCanvas,
            event.getID(),
            event.getWhen(),
            event.getModifiersEx(),
            event.getKeyCode(),
            event.getKeyChar(),
            event.getKeyLocation());
    if (handleCaptureShortcut(forwarded)) return true;
    if (SpineFormShortcuts.isTopRowDigit(event)) {
      lastActiveCanvas.getEventManager().keyPressed(forwarded);
      return true;
    }
    return false;
  }

  private boolean isViewerWindow(Window window) {
    return lastActiveCanvas != null
        && lastActiveCanvas.isShowing()
        && SwingUtilities.getWindowAncestor(lastActiveCanvas) == window;
  }

  private boolean isNavigationViewerFocus(Component component) {
    return lastActiveCanvas != null
        && lastActiveCanvas.isShowing()
        && DicomContextReader.canvasFor(component)
            .filter(canvas -> canvas == lastActiveCanvas)
            .isPresent();
  }

  private void activateComposerPreview() {
    showDockable();
    if (ExtendedMode.MINIMIZED.equals(dockable.getExtendedMode())) {
      dockable.setExtendedMode(ExtendedMode.NORMALIZED);
    }
    Component focusTarget =
        exportButton.isEnabled() ? exportButton : views.focusTarget(ComposerViewLayout.PREVIEW);
    dockable.toFront(focusTarget);
    ComposerWindowSupport.activateWindow(SwingUtilities.getWindowAncestor(this), focusTarget);
  }

  private void activatePhraseSearch() {
    if (currentDraft == null) return;
    showDockable();
    if (ExtendedMode.MINIMIZED.equals(dockable.getExtendedMode())) {
      dockable.setExtendedMode(ExtendedMode.NORMALIZED);
    }
    views.show(ComposerViewLayout.COMPOSE);
    JTextField searchField = reportQuickPhrases.searchField();
    dockable.toFront(searchField);
    ComposerWindowSupport.activateWindow(SwingUtilities.getWindowAncestor(this), searchField);
    reportQuickPhrases.scrollRectToVisible(
        new Rectangle(0, 0, reportQuickPhrases.getWidth(), reportQuickPhrases.getHeight()));
    reportQuickPhrases.focusSearch();
    SwingUtilities.invokeLater(reportQuickPhrases::focusSearch);
  }

  @Override
  protected void changeToolWindowAnchor(CLocation clocation) {
    GuiExecutor.execute(this::updatePopOutButton);
  }

  private void buildInterface() {
    setLayout(new BorderLayout(0, 6));
    setBorder(GuiUtils.getEmptyBorder(8, 8, 8, 8));
    add(buildCaseHeader(), BorderLayout.NORTH);
    aiReview.navigation(astraNavigation);
    aiReview.localActions(this::openDicomFolder, astraAction);
    aiReview.worklistAction(this::showWorklist, this::matchesLoadedRead);
    views =
        new ComposerViewLayout(
            List.of("Compose", "Key Images", "Preview", "AI Review"),
            List.of(buildComposeTab(), buildKeyImageTab(), buildPreviewTab(), aiReview));
    views.setMode(savedViewLayout());
    updateViewLayoutButton();
    navigationShortcuts =
        new ComposerNavigationShortcuts(
            this,
            views,
            exportButton,
            this::isNavigationViewerFocus,
            this::isViewerWindow,
            this::cancelKeyImagePreview,
            this::activateComposerPreview,
            this::activatePhraseSearch);
    navigationShortcuts.updateTooltips();
    markingMode =
        new AiMarkingMode(
            this, navigationShortcuts::acceptsFocus, aiMarks, this::updateMarkingControls);
    chordMode =
        new ChordMode(
            this,
            this::visibleChordGrammar,
            this::isViewerWindow,
            this::isStructuredFormTextFocus,
            this::isChordFormTextFocus,
            this::exitStructuredFormTextFocus,
            this::submitVisibleStructuredForm);
    views.addVisibilityListener(
        () -> {
          cancelKeyImagePreview();
          if (!views.isVisible(ComposerViewLayout.AI_REVIEW)) aiReview.clearEvidence();
          boolean composeVisible = views.isVisible(ComposerViewLayout.COMPOSE);
          composeScrollPosition.setComposeSelected(composeVisible);
          shortcutHelp.setVisible(
              composeVisible
                  && (shoulderForm.isVisible()
                      || spineForms.values().stream().anyMatch(Component::isVisible)));
          savePendingStructuredFindings();
          if (views.isVisible(ComposerViewLayout.KEY_IMAGES)) {
            refreshCaptureViewports();
          }
        });
    add(views.component(), BorderLayout.CENTER);
    // The composer routes its own form shortcuts; keep the viewer fallback from taking them.
    putClientProperty(ViewerKeyFallback.HANDLES_OWN_KEYS, Boolean.TRUE);
    localSaveLabel.setBorder(GuiUtils.getEmptyBorder(3, 4, 3, 4));
    localSaveLabel.setToolTipText(
        "Drafts and training records stay on this computer. Export completes the annotation pass.");
    JPanel footer = new JPanel(new BorderLayout(0, 3));
    shortcutHelp.setEditable(false);
    shortcutHelp.setFocusable(false);
    shortcutHelp.setOpaque(false);
    shortcutHelp.setFont(localSaveLabel.getFont().deriveFont(11f));
    shortcutHelp.setBorder(GuiUtils.getEmptyBorder(3, 4, 3, 4));
    // Fixed height keeps hover targets stationary as the command hints change.
    shortcutHelp.setPreferredSize(
        new Dimension(0, shortcutHelp.getFontMetrics(shortcutHelp.getFont()).getHeight() * 4 + 6));
    shortcutHelp.setVisible(false);
    footer.add(shortcutHelp, BorderLayout.CENTER);
    localArchiveBox.setSelected(localArchive.getAsBoolean());
    localArchiveBox.setFocusable(false);
    localArchiveBox.setToolTipText(
        "<html>On: exported cases are kept on this computer, with report text, key images, study"
            + " identifiers, and DICOM copies for lumbar spines.<br>Off: no archive is kept, and"
            + " drafts are deleted "
            + TrainingCaseStore.UNARCHIVED_RETENTION.toDays()
            + " days after their last save.</html>");
    localArchiveBox.addActionListener(
        event -> {
          localArchive.set(localArchiveBox.isSelected());
          if (currentDraft == null) localSaveLabel.setText(idleSaveText());
        });
    recordWorkflowBox.setSelected(InteractionRecorder.isEnabled());
    recordWorkflowBox.setFocusable(false);
    recordWorkflowBox.setToolTipText(
        "<html>On: what you do in the viewer and the composer is logged on this computer, without"
            + " patient names, IDs, or typed text, so frequent steps can become macros.<br>Logs are"
            + " deleted after 30 days.</html>");
    recordWorkflowBox.addActionListener(
        event -> InteractionRecorder.setEnabled(recordWorkflowBox.isSelected()));
    JButton hangingButton = new JButton("Hanging…");
    hangingButton.setFocusable(false);
    hangingButton.setToolTipText(
        "<html>Layouts and sequence orders for the next-study and next-sequence keys</html>");
    hangingButton.addActionListener(event -> HangingProtocolsDialog.show(this));
    JPanel saveChoices = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
    saveChoices.add(hangingButton);
    saveChoices.add(recordWorkflowBox);
    saveChoices.add(localArchiveBox);
    JPanel saveStatus = new JPanel(new BorderLayout(6, 0));
    saveStatus.add(localSaveLabel, BorderLayout.CENTER);
    saveStatus.add(saveChoices, BorderLayout.EAST);
    footer.add(saveStatus, BorderLayout.SOUTH);
    add(footer, BorderLayout.SOUTH);
  }

  private JPanel buildCaseHeader() {
    JPanel header = new JPanel(new BorderLayout(8, 0));
    JPanel caseLabels = new JPanel();
    caseLabels.setLayout(new javax.swing.BoxLayout(caseLabels, javax.swing.BoxLayout.Y_AXIS));
    patientLabel.setFont(patientLabel.getFont().deriveFont(Font.BOLD, 14f));
    examLabel.setFont(examLabel.getFont().deriveFont(Font.PLAIN, 12f));
    accessionLabel.setForeground(
        GuiUtils.getUICore()
            .getSystemPreferences()
            .getColorProperty("Label.disabledForeground", Color.GRAY));
    caseLabels.add(patientLabel);
    caseLabels.add(examLabel);
    caseLabels.add(accessionLabel);
    header.add(caseLabels, BorderLayout.CENTER);

    popOutButton.setToolTipText("Move Report Composer to another monitor");
    popOutButton.setVerticalTextPosition(SwingConstants.CENTER);
    popOutButton.setHorizontalTextPosition(SwingConstants.RIGHT);
    popOutButton.addActionListener(event -> togglePopOut());
    viewLayoutButton.addActionListener(event -> toggleViewLayout());
    unexportedButton.setToolTipText("List the loaded studies whose packet has not been exported");
    unexportedButton.addActionListener(event -> showUnexportedStudies());
    updateViewLayoutButton();
    JPanel windowControls = new JPanel(new FlowLayout(FlowLayout.RIGHT, 4, 0));
    windowControls.setOpaque(false);
    windowControls.add(unexportedButton);
    windowControls.add(viewLayoutButton);
    windowControls.add(popOutButton);
    JPanel headerEnd = new JPanel(new BorderLayout());
    headerEnd.setOpaque(false);
    headerEnd.add(windowControls, BorderLayout.NORTH);
    headerEnd.add(readTimer, BorderLayout.SOUTH);
    header.add(headerEnd, BorderLayout.EAST);
    header.setBorder(
        BorderFactory.createCompoundBorder(
            BorderFactory.createMatteBorder(0, 0, 1, 0, Color.GRAY),
            GuiUtils.getEmptyBorder(0, 2, 8, 2)));
    return header;
  }

  private void showUnexportedStudies() {
    List<CaseContext> studies = DicomContextReader.loadedStudies();
    if (studies.isEmpty()) {
      showWarning("No studies are loaded in Weasis.");
      return;
    }
    // Queue the open draft first; the status read waits for pending saves.
    persistCurrentDraft();
    unexportedButton.setEnabled(false);
    caseRecorder
        .exportStatuses(studies.stream().map(CaseContext::draftKey).toList())
        .whenComplete(
            (statuses, error) ->
                GuiExecutor.execute(
                    () -> {
                      unexportedButton.setEnabled(true);
                      if (recorderDisposed) return;
                      if (error != null) {
                        LOGGER.warn("Export status could not be read: {}", diagnostic(error));
                        showWarning("Export status could not be read from the local drafts.");
                        return;
                      }
                      UnexportedStudiesDialog.show(
                          this,
                          studies.stream()
                              .map(
                                  study ->
                                      new UnexportedStudiesDialog.Row(
                                          study,
                                          statuses.getOrDefault(
                                              study.draftKey(),
                                              TrainingCaseStore.ExportStatus.UNREADABLE)))
                              .toList());
                    }));
  }

  private ComposerViewLayout.Mode savedViewLayout() {
    String saved = GuiUtils.getUICore().getLocalPersistence().getProperty(VIEW_LAYOUT_KEY, "");
    return ComposerViewLayout.Mode.COLUMNS.name().equals(saved)
        ? ComposerViewLayout.Mode.COLUMNS
        : ComposerViewLayout.Mode.TABS;
  }

  private void toggleViewLayout() {
    ComposerViewLayout.Mode next =
        views.mode() == ComposerViewLayout.Mode.TABS
            ? ComposerViewLayout.Mode.COLUMNS
            : ComposerViewLayout.Mode.TABS;
    cancelKeyImagePreview();
    views.setMode(next);
    GuiUtils.getUICore().getLocalPersistence().setProperty(VIEW_LAYOUT_KEY, next.name());
    updateViewLayoutButton();
    if (next == ComposerViewLayout.Mode.COLUMNS) {
      widenPopOutForColumns();
    }
  }

  private void updateViewLayoutButton() {
    boolean columns = views != null && views.mode() == ComposerViewLayout.Mode.COLUMNS;
    viewLayoutButton.setText(columns ? "Tabs" : "Side by Side");
    viewLayoutButton.setToolTipText(
        columns
            ? "Show Compose, Key Images, Preview and AI Review as tabs"
            : "Show Compose, Key Images and Preview / AI Review side by side (best popped out on a wide"
                + " monitor)");
  }

  /** A popped-out window sized for one view is widened to fit three columns on its monitor. */
  private void widenPopOutForColumns() {
    Window window = SwingUtilities.getWindowAncestor(this);
    if (!ExtendedMode.EXTERNALIZED.equals(dockable.getExtendedMode()) || window == null) return;
    Rectangle current = window.getBounds();
    Rectangle display = window.getGraphicsConfiguration().getBounds();
    Rectangle wanted = preferredPopOutBounds(display, ComposerViewLayout.Mode.COLUMNS);
    if (current.width >= wanted.width) return;
    int x = Math.max(display.x, Math.min(current.x, display.x + display.width - wanted.width));
    CLocation location = CLocation.external(x, current.y, wanted.width, current.height);
    dockable.setDefaultLocation(ExtendedMode.EXTERNALIZED, location);
    dockable.setLocation(location);
  }

  private void togglePopOut() {
    if (ExtendedMode.EXTERNALIZED.equals(dockable.getExtendedMode())) {
      dockable.setResizeLocked(true);
      dockable.setExtendedMode(ExtendedMode.NORMALIZED);
      return;
    }

    installNativePopOutWindow();
    Rectangle bounds = preferredPopOutBounds(targetDisplayBounds(), views.mode());
    CLocation externalLocation =
        CLocation.external(bounds.x, bounds.y, bounds.width, bounds.height);
    dockable.setDefaultLocation(ExtendedMode.EXTERNALIZED, externalLocation);
    dockable.setResizeLocked(false);
    dockable.setLocation(externalLocation);
  }

  private Rectangle targetDisplayBounds() {
    GraphicsEnvironment environment = GraphicsEnvironment.getLocalGraphicsEnvironment();
    GraphicsConfiguration currentConfiguration = getGraphicsConfiguration();
    GraphicsDevice currentDevice =
        currentConfiguration == null
            ? environment.getDefaultScreenDevice()
            : currentConfiguration.getDevice();
    GraphicsDevice targetDevice = currentDevice;
    for (GraphicsDevice device : environment.getScreenDevices()) {
      if (!device.equals(currentDevice)) {
        targetDevice = device;
        break;
      }
    }
    return ExternalDisplay.onScreen(targetDevice).screenBounds();
  }

  static Rectangle preferredPopOutBounds(Rectangle displayBounds) {
    return preferredPopOutBounds(displayBounds, ComposerViewLayout.Mode.TABS);
  }

  static Rectangle preferredPopOutBounds(Rectangle displayBounds, ComposerViewLayout.Mode mode) {
    int margin =
        Math.min(24, Math.max(0, Math.min(displayBounds.width, displayBounds.height) / 20));
    int availableWidth = Math.max(1, displayBounds.width - margin * 2);
    int availableHeight = Math.max(1, displayBounds.height - margin * 2);
    int width = Math.min(mode == ComposerViewLayout.Mode.COLUMNS ? 1800 : 600, availableWidth);
    int height = Math.min(1100, availableHeight);
    return new Rectangle(displayBounds.x + margin, displayBounds.y + margin, width, height);
  }

  private void updatePopOutButton() {
    boolean poppedOut = ExtendedMode.EXTERNALIZED.equals(dockable.getExtendedMode());
    dockable.setResizeLocked(!poppedOut);
    popOutButton.setText(poppedOut ? "Dock Back" : "Pop Out");
    popOutButton.setToolTipText(
        poppedOut
            ? "Return Report Composer to the Weasis window"
            : "Move Report Composer to another monitor");
  }

  private void installNativePopOutWindow() {
    if (!nativePopOutInstalled && dockable.getControl() != null) {
      nativePopOutInstalled =
          ComposerWindowSupport.installNativePopOut(
              dockable.getControl(), dockable.intern(), BUTTON_NAME);
    }
  }

  private Component buildComposeTab() {
    JPanel content = verticalPanel();
    content.add(fillWidth(buildExamSelector()));
    content.add(fillWidth(buildReportInstructions()));
    content.add(fillWidth(lumbarLevels));
    for (SpineRegion region : SpineRegion.values()) {
      SpineFormPanel form = new SpineFormPanel(region);
      form.setVisible(false);
      form.addSubmitListener(event -> saveSpineFindings(form));
      form.addOtherFindingListener(event -> showOtherStructuredFinding());
      form.shortcuts().setTextRoot(this);
      form.shortcuts()
          .setHelpListener(
              text -> {
                if (form.isVisible() && !text.equals(shortcutHelp.getText()))
                  shortcutHelp.setText(text);
              });
      form.shortcuts().setViewerShortcutHandler(this::forwardComposerViewerShortcut);
      form.shortcuts().setViewerWindowPredicate(this::isViewerWindow);
      spineForms.put(region, form);
      content.add(fillWidth(form));
    }
    shoulderForm.setVisible(false);
    shoulderForm.addSubmitListener(event -> saveShoulderFindings());
    shoulderForm.addOtherFindingListener(event -> showOtherStructuredFinding());
    shoulderForm.shortcuts().setTextRoot(this);
    shoulderForm
        .shortcuts()
        .setHelpListener(
            text -> {
              if (shoulderForm.isVisible() && !text.equals(shortcutHelp.getText()))
                shortcutHelp.setText(text);
            });
    shoulderForm.shortcuts().setViewerShortcutHandler(this::forwardComposerViewerShortcut);
    shoulderForm
        .shortcuts()
        .setViewerWindowPredicate(
            window ->
                lastActiveCanvas != null
                    && lastActiveCanvas.isShowing()
                    && SwingUtilities.getWindowAncestor(lastActiveCanvas) == window);
    content.add(fillWidth(shoulderForm));
    kneeForm.setVisible(false);
    kneeForm.addSubmitListener(event -> saveKneeFindings());
    kneeForm.addOtherFindingListener(event -> showOtherStructuredFinding());
    content.add(fillWidth(kneeForm));
    brainForm.setVisible(false);
    brainForm.addSubmitListener(event -> saveBrainFindings());
    brainForm.addOtherFindingListener(event -> showOtherStructuredFinding());
    content.add(fillWidth(brainForm));
    wristForm.setVisible(false);
    wristForm.addSubmitListener(event -> saveWristFindings());
    wristForm.addOtherFindingListener(event -> showOtherStructuredFinding());
    content.add(fillWidth(wristForm));
    handForm.setVisible(false);
    handForm.addSubmitListener(event -> saveHandFindings());
    handForm.addOtherFindingListener(event -> showOtherStructuredFinding());
    content.add(fillWidth(handForm));
    ankleForm.setVisible(false);
    ankleForm.addSubmitListener(event -> saveAnkleFindings());
    ankleForm.addOtherFindingListener(event -> showOtherStructuredFinding());
    content.add(fillWidth(ankleForm));
    hipForm.setVisible(false);
    hipForm.addSubmitListener(event -> saveHipFindings());
    hipForm.addOtherFindingListener(event -> showOtherStructuredFinding());
    content.add(fillWidth(hipForm));
    genericFindingBuilder = buildFindingBuilder();
    content.add(fillWidth(genericFindingBuilder));
    content.add(fillWidth(buildFindingList()));
    ComposerSectionStyle.apply(content);
    composeScrollPane.setViewportView(content);
    NestedWheelScrolling.install(content);
    composeScrollPane.setBorder(BorderFactory.createEmptyBorder());
    composeScrollPane.setHorizontalScrollBarPolicy(JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
    composeScrollPane.getVerticalScrollBar().setUnitIncrement(16);
    return composeScrollPane;
  }

  private JPanel buildReportInstructions() {
    JPanel panel = new JPanel(new BorderLayout(4, 4));
    panel.setBorder(BorderFactory.createTitledBorder("Report text / instructions"));
    reportInstructions.setEnabled(false);
    reportInstructions
        .getDocument()
        .addDocumentListener(
            new DocumentListener() {
              @Override
              public void insertUpdate(DocumentEvent event) {
                reportInstructionsChanged();
              }

              @Override
              public void removeUpdate(DocumentEvent event) {
                reportInstructionsChanged();
              }

              @Override
              public void changedUpdate(DocumentEvent event) {
                reportInstructionsChanged();
              }
            });
    panel.add(reportQuickPhrases, BorderLayout.NORTH);
    panel.add(new JScrollPane(reportInstructions), BorderLayout.CENTER);
    return panel;
  }

  private JPanel buildExamSelector() {
    JPanel panel = new JPanel(new BorderLayout(6, 3));
    panel.setBorder(BorderFactory.createTitledBorder("MRI exam"));
    panel.add(new JLabel("Exam"), BorderLayout.WEST);
    panel.add(examCombo, BorderLayout.CENTER);
    examCombo.addActionListener(event -> examTemplateChanged());
    return panel;
  }

  private JPanel buildFindingBuilder() {
    JPanel builder = new JPanel(new GridBagLayout());
    builder.setBorder(BorderFactory.createTitledBorder("Finding phrase"));
    GridBagConstraints constraints = new GridBagConstraints();
    constraints.gridx = 0;
    constraints.gridy = 0;
    constraints.anchor = GridBagConstraints.LINE_START;
    constraints.insets = new Insets(3, 4, 3, 4);
    builder.add(new JLabel("Category"), constraints);
    constraints.gridy++;
    builder.add(new JLabel("Structure"), constraints);
    constraints.gridy++;
    builder.add(new JLabel("Finding"), constraints);
    constraints.gridy++;
    constraints.anchor = GridBagConstraints.FIRST_LINE_START;
    builder.add(new JLabel("Text"), constraints);
    constraints.gridy++;
    builder.add(new JLabel("Impression"), constraints);

    constraints.gridx = 1;
    constraints.gridy = 0;
    constraints.weightx = 1.0;
    constraints.fill = GridBagConstraints.HORIZONTAL;
    builder.add(categoryCombo, constraints);
    constraints.gridy++;
    builder.add(structureCombo, constraints);
    constraints.gridy++;
    builder.add(findingCombo, constraints);
    constraints.gridy++;
    constraints.fill = GridBagConstraints.BOTH;
    constraints.weighty = 0.5;
    builder.add(new JScrollPane(findingText), constraints);
    constraints.gridy++;
    builder.add(new JScrollPane(impressionText), constraints);
    constraints.gridy++;
    constraints.weighty = 0;
    constraints.fill = GridBagConstraints.HORIZONTAL;
    builder.add(includeInImpression, constraints);

    categoryCombo.addActionListener(event -> updateCategoryControls());
    structureCombo.addActionListener(event -> applyCatalogPhrase());
    findingCombo.addActionListener(event -> applyCatalogPhrase());
    includeInImpression.addActionListener(
        event -> impressionText.setEnabled(includeInImpression.isSelected()));

    saveFindingButton.setIcon(ResourceUtil.getIcon(ActionIcon.PLUS));
    saveFindingButton.setToolTipText("Add finding to the current study");
    saveFindingButton.addActionListener(event -> saveFinding());
    backToStructuredFormButton.setIcon(ResourceUtil.getIcon(ActionIcon.PREVIOUS));
    backToStructuredFormButton.setVisible(false);
    backToStructuredFormButton.addActionListener(event -> showStructuredForm());
    cancelEditButton.setVisible(false);
    cancelEditButton.addActionListener(event -> cancelFindingEdit());
    JPanel buttons =
        GuiUtils.getFlowLayoutPanel(
            FlowLayout.TRAILING,
            6,
            4,
            backToStructuredFormButton,
            cancelEditButton,
            saveFindingButton);
    constraints.gridy++;
    builder.add(buttons, constraints);
    return builder;
  }

  private JPanel buildFindingList() {
    JPanel panel = new JPanel(new BorderLayout(4, 4));
    panel.setBorder(BorderFactory.createTitledBorder("Current findings"));
    findingList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
    findingList.setVisibleRowCount(8);
    findingList.setCellRenderer(new TooltipListRenderer());
    findingList.addListSelectionListener(event -> refreshPreview());
    panel.add(new JScrollPane(findingList), BorderLayout.CENTER);

    JButton edit = iconButton(ActionIcon.DRAW_TEXT, "Edit selected finding");
    edit.addActionListener(event -> editSelectedFinding());
    JButton remove = iconButton(ActionIcon.SELECTION_DELETE, "Delete selected finding");
    remove.addActionListener(event -> removeSelectedFinding());
    JButton up = new JButton(GuiUtils.getUpArrowIcon());
    up.setToolTipText("Move finding up");
    up.addActionListener(event -> moveSelectedFinding(-1));
    JButton down = new JButton(GuiUtils.getDownArrowIcon());
    down.setToolTipText("Move finding down");
    down.addActionListener(event -> moveSelectedFinding(1));
    panel.add(
        GuiUtils.getFlowLayoutPanel(FlowLayout.TRAILING, 4, 2, edit, remove, up, down),
        BorderLayout.SOUTH);
    return panel;
  }

  private Component buildKeyImageTab() {
    JPanel content = new JPanel(new BorderLayout(5, 5));
    JPanel captureControls = verticalPanel();
    JPanel viewportSelector = new JPanel(new BorderLayout(5, 3));
    JLabel viewportLabel = new JLabel("Viewport");
    viewportLabel.setLabelFor(captureViewportCombo);
    viewportSelector.add(viewportLabel, BorderLayout.WEST);
    viewportSelector.add(captureViewportCombo, BorderLayout.CENTER);
    captureControls.add(fillWidth(viewportSelector));
    captureButton.setIcon(ResourceUtil.getIcon(ActionIcon.EDIT_KEY_IMAGE));
    captureButton.setEnabled(false);
    captureButton.addActionListener(event -> captureKeyImage());
    captureViewportCombo.setMaximumRowCount(4);
    captureViewportCombo.addActionListener(event -> updateCaptureViewportTooltip());
    captureControls.add(GuiUtils.getFlowLayoutPanel(FlowLayout.TRAILING, 0, 4, captureButton));
    // The key image controls keep to the top; the rest of the view is the chord key reference.
    JPanel keyImages = new JPanel(new BorderLayout(5, 5));
    keyImages.add(captureControls, BorderLayout.NORTH);

    keyImageList.setVisibleRowCount(4);
    keyImageList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
    keyImageList.setCellRenderer(new TooltipListRenderer());
    keyImageList.addListSelectionListener(
        event -> {
          KeyImageCapture selected = keyImageList.getSelectedValue();
          updatingKeyImageCaption = true;
          try {
            keyImageCaption.setText(selected == null ? "" : selected.caption());
            ComposerTextEditing.forgetHistory(keyImageCaption);
          } finally {
            updatingKeyImageCaption = false;
          }
          refreshFindingLink();
        });
    keyImages.add(new JScrollPane(keyImageList), BorderLayout.CENTER);

    JPanel captionPanel = new JPanel(new BorderLayout(4, 4));
    captionPanel.setBorder(BorderFactory.createTitledBorder("Arrow instruction"));
    captionPanel.add(new JScrollPane(keyImageCaption), BorderLayout.CENTER);
    JPanel linkPanel = new JPanel(new BorderLayout(4, 4));
    linkPanel.add(new JLabel("Finding"), BorderLayout.WEST);
    keyImageFinding.setToolTipText(
        "Associate this key image with a finding; suggested links can be corrected here.");
    keyImageFinding.addActionListener(event -> updateFindingLink());
    linkPanel.add(keyImageFinding, BorderLayout.CENTER);
    captionPanel.add(linkPanel, BorderLayout.NORTH);
    JButton updateCaption = new JButton("Update Caption");
    updateCaption.addActionListener(event -> updateKeyImageCaption());
    JButton remove = iconButton(ActionIcon.SELECTION_DELETE, "Delete selected key image");
    remove.addActionListener(event -> removeSelectedKeyImage());
    captionPanel.add(
        GuiUtils.getFlowLayoutPanel(FlowLayout.TRAILING, 4, 2, remove, updateCaption),
        BorderLayout.SOUTH);
    keyImages.add(captionPanel, BorderLayout.SOUTH);
    content.add(keyImages, BorderLayout.NORTH);
    content.add(buildChordReference(), BorderLayout.CENTER);
    return content;
  }

  private Component buildChordReference() {
    chordReference.setEditable(false);
    // Focus in a text component would switch chord mode off.
    chordReference.setFocusable(false);
    chordReference.setFont(
        new Font(Font.MONOSPACED, Font.PLAIN, chordReference.getFont().getSize()));
    chordReferenceScroll.setBorder(chordReferenceBorder);
    refreshChordReference();
    return chordReferenceScroll;
  }

  private Component visibleStructuredForm() {
    if (shoulderForm.isVisible()) return shoulderForm;
    if (kneeForm.isVisible()) return kneeForm;
    if (brainForm.isVisible()) return brainForm;
    if (wristForm.isVisible()) return wristForm;
    if (handForm.isVisible()) return handForm;
    if (ankleForm.isVisible()) return ankleForm;
    if (hipForm.isVisible()) return hipForm;
    return spineForms.values().stream().filter(Component::isVisible).findFirst().orElse(null);
  }

  private boolean isStructuredFormTextFocus(Component focus) {
    Component form = visibleStructuredForm();
    return form != null && focus != null && SwingUtilities.isDescendingFrom(focus, form);
  }

  private boolean isChordFormTextFocus(Component focus) {
    Component form = visibleStructuredForm();
    return form != null
        && form != shoulderForm
        && !(form instanceof SpineFormPanel)
        && focus != null
        && SwingUtilities.isDescendingFrom(focus, form);
  }

  private void exitStructuredFormTextFocus(boolean returnToViewer) {
    if (returnToViewer && lastActiveCanvas != null && lastActiveCanvas.isShowing()) {
      ComposerWindowSupport.activateWindow(
          SwingUtilities.getWindowAncestor(lastActiveCanvas), lastActiveCanvas);
      return;
    }
    Component form = visibleStructuredForm();
    if (form != null) {
      form.requestFocusInWindow();
    } else {
      requestFocusInWindow();
    }
  }

  private void submitVisibleStructuredForm() {
    if (shoulderForm.isVisible()) {
      shoulderForm.submitFromKeyboard();
    } else if (kneeForm.isVisible()) {
      saveKneeFindings();
    } else if (brainForm.isVisible()) {
      saveBrainFindings();
    } else if (wristForm.isVisible()) {
      saveWristFindings();
    } else if (handForm.isVisible()) {
      saveHandFindings();
    } else if (ankleForm.isVisible()) {
      saveAnkleFindings();
    } else if (hipForm.isVisible()) {
      saveHipFindings();
    } else {
      spineForms.values().stream()
          .filter(Component::isVisible)
          .findFirst()
          .ifPresent(SpineFormPanel::submitFromKeyboard);
    }
  }

  /** The chords of the structured form on screen, if it has any. */
  private ChordGrammar visibleChordGrammar() {
    Component focus =
        java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().getFocusOwner();
    if (AstraReviewPanel.ownsFocus(focus)) return null;
    if (shoulderForm.isVisible()) {
      return chordGrammars.computeIfAbsent(
          shoulderForm, form -> new ShoulderChordEngine(shoulderForm));
    }
    if (kneeForm.isVisible()) {
      return chordGrammars.computeIfAbsent(kneeForm, form -> new FormChordEngine(kneeForm));
    }
    if (ankleForm.isVisible()) {
      return chordGrammars.computeIfAbsent(ankleForm, form -> new FormChordEngine(ankleForm));
    }
    if (hipForm.isVisible()) {
      return chordGrammars.computeIfAbsent(hipForm, form -> new FormChordEngine(hipForm));
    }
    if (wristForm.isVisible()) {
      return chordGrammars.computeIfAbsent(wristForm, form -> new FormChordEngine(wristForm));
    }
    if (handForm.isVisible()) {
      return chordGrammars.computeIfAbsent(handForm, form -> new FormChordEngine(handForm));
    }
    return spineForms.values().stream()
        .filter(Component::isVisible)
        .findFirst()
        .map(form -> chordGrammars.computeIfAbsent(form, key -> new ChordEngine(form)))
        .orElse(null);
  }

  private void updateChordReference(String form, String text) {
    if (text.equals(chordReference.getText())) return;
    chordReferenceBorder.setTitle(form.isEmpty() ? "Chord keys" : "Chord keys · " + form);
    chordReference.setText(text);
    chordReference.setCaretPosition(0);
    chordReferenceScroll.repaint();
  }

  /** Shows the chord keys of the structured form on screen. */
  private void refreshChordReference() {
    Optional<SpineRegion> region =
        spineForms.entrySet().stream()
            .filter(entry -> entry.getValue().isVisible())
            .map(Map.Entry::getKey)
            .findFirst();
    if (shoulderForm.isVisible()) {
      updateChordReference("Shoulder", ShoulderChordEngine.REFERENCE);
    } else if (kneeForm.isVisible()) {
      updateChordReference("Knee", KneeFormPanel.CHORD_REFERENCE);
    } else if (ankleForm.isVisible()) {
      updateChordReference("Ankle", AnkleFormPanel.CHORD_REFERENCE);
    } else if (hipForm.isVisible()) {
      updateChordReference("Hip", HipFormPanel.CHORD_REFERENCE);
    } else if (wristForm.isVisible()) {
      updateChordReference("Wrist", WristFormPanel.CHORD_REFERENCE);
    } else if (handForm.isVisible()) {
      updateChordReference("Hand", HandFormPanel.CHORD_REFERENCE);
    } else if (region.isPresent()) {
      updateChordReference(region.get().formLabel(), ChordEngine.reference(region.get()));
    } else {
      updateChordReference("", "Chord keys work on the structured spine and joint forms.");
    }
  }

  private Component buildPreviewTab() {
    JPanel content = new JPanel(new BorderLayout(5, 5));
    previewArea.setEditable(false);
    JScrollPane previewScroll = new JScrollPane(previewArea);
    previewScroll.setHorizontalScrollBarPolicy(JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
    content.add(previewScroll, BorderLayout.CENTER);

    JPanel controls = verticalPanel();
    outputFolderLabel.setToolTipText(outputDirectory == null ? null : outputDirectory.toString());
    controls.add(outputFolderLabel);
    JButton chooseFolder = new JButton("Choose Transcription Folder");
    chooseFolder.setIcon(ResourceUtil.getIcon(ActionIcon.OPEN_EXTERNAL));
    chooseFolder.addActionListener(event -> chooseOutputDirectory());
    JButton copy = new JButton("Copy Report Text");
    copy.setIcon(ResourceUtil.getIcon(ActionIcon.EXPORT_CLIPBOARD));
    copy.addActionListener(event -> copyReportText());
    exportButton.setIcon(ResourceUtil.getIcon(ActionIcon.EXPORT_ANNOTATIONS));
    exportButton.addActionListener(event -> exportPacket());
    openExportButton.setEnabled(false);
    openExportButton.addActionListener(event -> openLastExport());
    controls.add(GuiUtils.getFlowLayoutPanel(FlowLayout.TRAILING, 4, 3, chooseFolder));
    controls.add(GuiUtils.getFlowLayoutPanel(FlowLayout.TRAILING, 4, 3, copy));
    controls.add(
        GuiUtils.getFlowLayoutPanel(FlowLayout.TRAILING, 4, 3, exportButton, openExportButton));
    aiPacketButton.setToolTipText(
        "Write the labelled images and request a vision model would receive to a local folder."
            + " Nothing is sent.");
    aiPacketButton.addActionListener(event -> exportAiPacket());
    astraAction.putValue(
        Action.SHORT_DESCRIPTION,
        "Review native MRI slices locally before an optional blinded research request.");
    refreshAstraButton();
    controls.add(
        GuiUtils.getFlowLayoutPanel(
            FlowLayout.TRAILING, 4, 3, new JButton(astraAction), aiPacketButton));
    aiReportsPanel.setVisible(false);
    controls.add(aiReportsPanel);
    markingButton.setFocusable(false);
    markingButton.addActionListener(event -> markingMode.toggle());
    clearRingsButton.setFocusable(false);
    clearRingsButton.setEnabled(false);
    clearRingsButton.addActionListener(event -> clearRings());
    controls.add(
        GuiUtils.getFlowLayoutPanel(FlowLayout.TRAILING, 4, 3, markingButton, clearRingsButton));
    controls.add(statusLabel);
    content.add(controls, BorderLayout.SOUTH);
    return content;
  }

  private void initializeCatalogControls() {
    updatingCatalogControls = true;
    for (ExamTemplate exam : MriFindingCatalog.exams()) {
      examCombo.addItem(exam);
    }
    examCombo.setSelectedItem(MriFindingCatalog.defaultExam());
    updatingCatalogControls = false;
    updateCatalogControls();
    scheduleDraftSave();
  }

  private void examTemplateChanged() {
    if (updatingCatalogControls) {
      return;
    }
    if (currentDraft != null && examCombo.getSelectedItem() instanceof ExamTemplate exam) {
      draftExamTemplates.put(currentDraft.context().draftKey(), exam);
    }
    structuredFormMode = selectedExamHasStructuredForm();
    updateCatalogControls();
    scheduleDraftSave();
  }

  private void updateCatalogControls() {
    if (updatingCatalogControls) {
      return;
    }
    ExamTemplate exam = selectedExamTemplate();
    aiReview.template(exam);
    reportQuickPhrases.setContext(exam, activeStudyKey);
    lumbarLevels.setContext(
        exam,
        currentDraft == null ? null : activeStudyKey,
        activeStudyContext == null ? null : activeStudyContext.studyInstanceUid());
    updatingCatalogControls = true;
    categoryCombo.removeAllItems();
    for (String category : MriFindingCatalog.categories(exam)) {
      categoryCombo.addItem(category);
    }
    populateCategoryControls(exam, (String) categoryCombo.getSelectedItem());
    updatingCatalogControls = false;
    applyCatalogPhrase();
    updateFindingBuilderVisibility();
  }

  private void updateCategoryControls() {
    if (updatingCatalogControls) {
      return;
    }
    updatingCatalogControls = true;
    populateCategoryControls(selectedExamTemplate(), (String) categoryCombo.getSelectedItem());
    updatingCatalogControls = false;
    applyCatalogPhrase();
  }

  private void populateCategoryControls(ExamTemplate exam, String category) {
    structureCombo.removeAllItems();
    for (String structure : MriFindingCatalog.structures(exam, category)) {
      structureCombo.addItem(structure);
    }
    findingCombo.removeAllItems();
    for (FindingChoice finding : MriFindingCatalog.findings(exam, category)) {
      findingCombo.addItem(finding);
    }
  }

  private ExamTemplate selectedExamTemplate() {
    return examCombo.getSelectedItem() instanceof ExamTemplate exam
        ? exam
        : MriFindingCatalog.defaultExam();
  }

  private void selectExamTemplate(ExamTemplate exam) {
    InteractionRecorder.record("composer_exam", Map.of("exam", exam.name()));
    updatingCatalogControls = true;
    examCombo.setSelectedItem(exam);
    updatingCatalogControls = false;
    structuredFormMode = hasStructuredForm(exam);
    updateCatalogControls();
  }

  private void updateFormHud() {
    FormHud.Model model = null;
    if (!FORM_HUD_ENABLED) {
      formHud.setModel(null);
      return;
    }
    if (isDisplayable() && shoulderForm.isVisible()) {
      model = shoulderHudModel;
    } else if (isDisplayable()) {
      model =
          spineForms.entrySet().stream()
              .filter(entry -> entry.getValue().isVisible())
              .map(
                  entry ->
                      spineHudModels.computeIfAbsent(
                          entry.getKey(), region -> new SpineHudModel(entry.getValue())))
              .findFirst()
              .orElse(null);
    }
    formHud.setModel(model);
  }

  private void updateFindingBuilderVisibility() {
    if (genericFindingBuilder == null) {
      return;
    }
    Optional<SpineRegion> selectedRegion = selectedSpineRegion();
    boolean showStructuredSpine =
        selectedRegion.isPresent() && structuredFormMode && editingFindingId == null;
    boolean showStructuredShoulder =
        selectedExamTemplate() == ExamTemplate.SHOULDER
            && structuredFormMode
            && editingFindingId == null;
    boolean showStructuredKnee =
        selectedExamTemplate() == ExamTemplate.KNEE
            && structuredFormMode
            && editingFindingId == null;
    boolean showStructuredBrain =
        selectedExamTemplate() == ExamTemplate.BRAIN
            && structuredFormMode
            && editingFindingId == null;
    boolean showStructuredWrist =
        selectedExamTemplate() == ExamTemplate.WRIST
            && structuredFormMode
            && editingFindingId == null;
    boolean showStructuredHand =
        selectedExamTemplate() == ExamTemplate.HAND
            && structuredFormMode
            && editingFindingId == null;
    boolean showStructuredHip =
        selectedExamTemplate() == ExamTemplate.HIP
            && structuredFormMode
            && editingFindingId == null;
    boolean showStructuredAnkle =
        selectedExamTemplate() == ExamTemplate.ANKLE
            && structuredFormMode
            && editingFindingId == null;
    spineForms.forEach(
        (region, form) ->
            form.setVisible(showStructuredSpine && region == selectedRegion.orElse(null)));
    shortcutHelp.setVisible(
        (showStructuredSpine || showStructuredShoulder)
            && views.isVisible(ComposerViewLayout.COMPOSE));
    shoulderForm.setVisible(showStructuredShoulder);
    updateFormHud();
    kneeForm.setVisible(showStructuredKnee);
    SectionJumpBar jumpBar =
        showStructuredSpine
            ? spineForms.get(selectedRegion.get()).jumpBar()
            : showStructuredShoulder
                ? shoulderForm.jumpBar()
                : showStructuredKnee
                    ? kneeForm.jumpBar()
                    : showStructuredAnkle
                        ? ankleForm.jumpBar()
                        : showStructuredHip ? hipForm.jumpBar() : null;
    // As the scroll pane's column header, the bar stays put while the form scrolls.
    if (composeScrollPane.getColumnHeader() == null
        || composeScrollPane.getColumnHeader().getView() != jumpBar) {
      composeScrollPane.setColumnHeaderView(jumpBar);
    }
    refreshJumpBar();
    brainForm.setVisible(showStructuredBrain);
    wristForm.setVisible(showStructuredWrist);
    handForm.setVisible(showStructuredHand);
    ankleForm.setVisible(showStructuredAnkle);
    hipForm.setVisible(showStructuredHip);
    refreshChordReference();
    // The phrase editor opens only to edit a finding or from a form's Other Finding button.
    genericFindingBuilder.setVisible(
        editingFindingId != null || (selectedExamHasStructuredForm() && !structuredFormMode));
    backToStructuredFormButton.setVisible(
        selectedExamHasStructuredForm()
            && !showStructuredSpine
            && !showStructuredShoulder
            && !showStructuredKnee
            && !showStructuredBrain
            && !showStructuredWrist
            && !showStructuredHand
            && !showStructuredAnkle
            && !showStructuredHip
            && editingFindingId == null);
    if (selectedRegion.isPresent()) {
      backToStructuredFormButton.setText(selectedRegion.get().formLabel() + " Form");
    } else if (selectedExamTemplate() == ExamTemplate.SHOULDER) {
      backToStructuredFormButton.setText("Shoulder Form");
    } else if (selectedExamTemplate() == ExamTemplate.KNEE) {
      backToStructuredFormButton.setText("Knee Form");
    } else if (selectedExamTemplate() == ExamTemplate.BRAIN) {
      backToStructuredFormButton.setText("Brain Form");
    } else if (selectedExamTemplate() == ExamTemplate.WRIST) {
      backToStructuredFormButton.setText("Wrist Form");
    } else if (selectedExamTemplate() == ExamTemplate.HAND) {
      backToStructuredFormButton.setText("Hand Form");
    } else if (selectedExamTemplate() == ExamTemplate.ANKLE) {
      backToStructuredFormButton.setText("Ankle Form");
    } else if (selectedExamTemplate() == ExamTemplate.HIP) {
      backToStructuredFormButton.setText("Hip Form");
    }
    revalidate();
    repaint();
  }

  private Optional<SpineRegion> selectedSpineRegion() {
    return SpineRegion.fromExam(selectedExamTemplate());
  }

  private boolean selectedExamHasStructuredForm() {
    return hasStructuredForm(selectedExamTemplate());
  }

  private static boolean hasStructuredForm(ExamTemplate exam) {
    return exam == ExamTemplate.SHOULDER
        || exam == ExamTemplate.KNEE
        || exam == ExamTemplate.BRAIN
        || exam == ExamTemplate.WRIST
        || exam == ExamTemplate.HAND
        || exam == ExamTemplate.ANKLE
        || exam == ExamTemplate.HIP
        || SpineRegion.fromExam(exam).isPresent();
  }

  private void showOtherStructuredFinding() {
    structuredFormMode = false;
    updateFindingBuilderVisibility();
    applyCatalogPhrase();
    scheduleDraftSave();
  }

  private void showStructuredForm() {
    structuredFormMode = true;
    updateFindingBuilderVisibility();
    scheduleDraftSave();
  }

  private void applyCatalogPhrase() {
    if (editingFindingId != null) {
      return;
    }
    GeneratedFinding generated =
        MriFindingCatalog.generate(
            selectedExamTemplate(),
            (String) categoryCombo.getSelectedItem(),
            (String) structureCombo.getSelectedItem(),
            (FindingChoice) findingCombo.getSelectedItem());
    updatingGenericInput = true;
    try {
      findingText.setText(generated.findingText());
      impressionText.setText(generated.impressionText());
      boolean include = !generated.impressionText().isBlank();
      includeInImpression.setSelected(include);
      impressionText.setEnabled(include);
      pendingGenericInput = false;
    } finally {
      updatingGenericInput = false;
    }
  }

  private void installDraftRecording() {
    draftSaveTimer.setRepeats(false);
    previewRefreshTimer.setRepeats(false);
    spineForms.values().forEach(form -> ComposerFormState.watch(form, this::scheduleDraftSave));
    ComposerFormState.watch(shoulderForm, this::scheduleDraftSave);
    ComposerFormState.watch(kneeForm, this::scheduleDraftSave);
    ComposerFormState.watch(brainForm, this::scheduleDraftSave);
    ComposerFormState.watch(wristForm, this::scheduleDraftSave);
    ComposerFormState.watch(handForm, this::scheduleDraftSave);
    ComposerFormState.watch(ankleForm, this::scheduleDraftSave);
    ComposerFormState.watch(hipForm, this::scheduleDraftSave);
    Runnable genericChanged =
        () -> {
          if (!updatingGenericInput && !updatingTrainingState && currentDraft != null) {
            pendingGenericInput = true;
            scheduleDraftSave();
          }
        };
    ComposerFormState.watch(findingText, genericChanged);
    ComposerFormState.watch(impressionText, genericChanged);
    ComposerFormState.watch(includeInImpression, genericChanged);
    ComposerFormState.watch(
        keyImageCaption,
        () -> {
          KeyImageCapture image = keyImageList.getSelectedValue();
          if (!updatingKeyImageCaption
              && !updatingTrainingState
              && image != null
              && currentDraft != null) {
            image.setCaption(keyImageCaption.getText());
            scheduleDraftSave();
          }
        });
  }

  private void refreshJumpBar() {
    if (composeScrollPane.getColumnHeader() != null
        && composeScrollPane.getColumnHeader().getView() instanceof SectionJumpBar bar) {
      bar.refresh();
    }
  }

  private void scheduleDraftSave() {
    refreshJumpBar();
    if (currentDraft == null || updatingTrainingState || recordingDraft || recorderDisposed) return;
    draftChangeGeneration++;
    localSaveLabel.setText("Saving locally…");
    draftSaveTimer.restart();
  }

  private TrainingCaseSnapshot snapshotCurrentDraft() {
    if (currentDraft == null) return null;
    recordingDraft = true;
    try {
      savePendingStructuredFindings();
      JsonNode state = captureEditorState();
      draftEditorStates.put(currentDraft.context().draftKey(), state);
      return TrainingCaseSnapshot.capture(currentDraft, selectedExamTemplate().name(), state);
    } finally {
      recordingDraft = false;
    }
  }

  private void persistCurrentDraft() {
    draftSaveTimer.stop();
    if (currentDraft == null || updatingTrainingState || recordingDraft || recorderDisposed) return;
    saveSnapshot(snapshotCurrentDraft());
  }

  private void saveSnapshot(TrainingCaseSnapshot snapshot) {
    long generation = ++saveGeneration;
    caseRecorder
        .requestSave(snapshot)
        .whenComplete(
            (ignored, error) ->
                GuiExecutor.execute(
                    () -> {
                      if (generation == saveGeneration
                          && snapshot.studyKey().equals(activeStudyKey)) {
                        localSaveLabel.setText(
                            error == null
                                ? "Saved locally"
                                : "Local save failed — draft remains in memory");
                      }
                      if (error != null) {
                        LOGGER.warn("Local draft save failed: {}", diagnostic(error));
                      }
                    }));
  }

  void disposeTrainingCapture() {
    GuiExecutor.execute(
        () -> {
          cancelKeyImagePreview();
          if (!recorderDisposed) {
            previewRefreshTimer.stop();
            persistCurrentDraft();
            readTimer.dispose();
            recorderDisposed = true;
            caseRecorder.close();
            reportQuickPhrases.close();
            aiReview.study(null, null, null);
            lumbarLevels.close();
          }
        });
  }

  private JsonNode captureEditorState() {
    ObjectNode state = JsonNodeFactory.instance.objectNode();
    state.put("schemaVersion", 1);
    ObjectNode forms = state.putObject("forms");
    spineForms.forEach((region, form) -> forms.set(region.name(), ComposerFormState.capture(form)));
    forms.set("SHOULDER", ComposerFormState.capture(shoulderForm));
    forms.set("KNEE", ComposerFormState.capture(kneeForm));
    forms.set("BRAIN", ComposerFormState.capture(brainForm));
    forms.set("WRIST", ComposerFormState.capture(wristForm));
    forms.set("HAND", ComposerFormState.capture(handForm));
    forms.set("ANKLE", ComposerFormState.capture(ankleForm));
    forms.set("HIP", ComposerFormState.capture(hipForm));
    ObjectNode trackers = state.putObject("trackers");
    trackers.set("spine", spineFindingTracker.captureState(currentDraft));
    trackers.set("shoulder", shoulderFindingTracker.captureState(currentDraft));
    trackers.set("knee", kneeFindingTracker.captureState(currentDraft));
    trackers.set("brain", brainFindingTracker.captureState(currentDraft));
    trackers.set("wrist", wristFindingTracker.captureState(currentDraft));
    trackers.set("hand", handFindingTracker.captureState(currentDraft));
    trackers.set("ankle", ankleFindingTracker.captureState(currentDraft));
    trackers.set("hip", hipFindingTracker.captureState(currentDraft));
    state.put("findingText", findingText.getText());
    state.put("impressionText", impressionText.getText());
    state.put("includeInImpression", includeInImpression.isSelected());
    state.put("structuredFormMode", structuredFormMode);
    state.put("editingFindingId", editingFindingId == null ? "" : editingFindingId);
    state.put("pendingGenericInput", pendingGenericInput);
    ObjectNode reviews = aiReview.state();
    if (!reviews.isEmpty()) state.set("astraReviews", reviews);
    return state;
  }

  private void restoreEditorState(JsonNode state) {
    if (state == null || state.path("schemaVersion").asInt() != 1) return;
    JsonNode forms = state.path("forms");
    spineForms.forEach(
        (region, form) -> ComposerFormState.restore(form, forms.path(region.name())));
    ComposerFormState.restore(shoulderForm, forms.path("SHOULDER"));
    ComposerFormState.restore(kneeForm, forms.path("KNEE"));
    ComposerFormState.restore(brainForm, forms.path("BRAIN"));
    ComposerFormState.restore(wristForm, forms.path("WRIST"));
    ComposerFormState.restore(handForm, forms.path("HAND"));
    ComposerFormState.restore(ankleForm, forms.path("ANKLE"));
    ComposerFormState.restore(hipForm, forms.path("HIP"));
    findingText.setText(state.path("findingText").asText());
    impressionText.setText(state.path("impressionText").asText());
    includeInImpression.setSelected(state.path("includeInImpression").asBoolean());
    impressionText.setEnabled(includeInImpression.isSelected());
    structuredFormMode =
        state.path("structuredFormMode").asBoolean(selectedExamHasStructuredForm());
    String editing = state.path("editingFindingId").asText();
    editingFindingId = selectedFindingById(editing) == null ? null : editing;
    pendingGenericInput = state.path("pendingGenericInput").asBoolean();
    saveFindingButton.setText(editingFindingId == null ? "Add" : "Update");
    saveFindingButton.setIcon(
        ResourceUtil.getIcon(editingFindingId == null ? ActionIcon.PLUS : ActionIcon.DRAW_TEXT));
    cancelEditButton.setVisible(editingFindingId != null);
    updateFindingBuilderVisibility();
    JsonNode trackers = state.path("trackers");
    spineForms
        .values()
        .forEach(
            form ->
                spineFindingTracker.restoreSelection(
                    currentDraft, form.selection(), trackers.path("spine")));
    shoulderFindingTracker.restoreSelection(
        currentDraft, shoulderForm.selection(), trackers.path("shoulder"));
    kneeFindingTracker.restoreSelection(currentDraft, kneeForm.selection(), trackers.path("knee"));
    brainFindingTracker.restoreSelection(
        currentDraft, brainForm.selection(), trackers.path("brain"));
    wristFindingTracker.restoreSelection(
        currentDraft, wristForm.selection(), trackers.path("wrist"));
    handFindingTracker.restoreSelection(currentDraft, handForm.selection(), trackers.path("hand"));
    ankleFindingTracker.restoreSelection(
        currentDraft, ankleForm.selection(), trackers.path("ankle"));
    hipFindingTracker.restoreSelection(currentDraft, hipForm.selection(), trackers.path("hip"));
  }

  private void synchronizeStudy() {
    synchronizeStudy(activeSelection());
    refreshCaptureViewports();
  }

  private Optional<Selection> activeSelection() {
    Optional<Selection> selection = DicomContextReader.fromVisible(lastInteractedCanvas);
    if (selection.isEmpty()) {
      selection = DicomContextReader.fromVisible(lastActiveCanvas);
    }
    if (selection.isEmpty()) {
      selection = DicomContextReader.selected();
    }
    if (selection.isEmpty()) {
      String preferredStudyUid =
          currentDraft == null ? "" : currentDraft.context().studyInstanceUid();
      selection = DicomContextReader.visibleStudy(preferredStudyUid);
    }
    return selection;
  }

  private void synchronizeStudy(Optional<Selection> selection) {
    CaseContext context =
        selection.filter(value -> value.context().hasStudy()).map(Selection::context).orElse(null);
    String key = context == null ? null : context.draftKey();
    updateOutputDirectory(
        key, selection.flatMap(value -> LocalImportDirectory.find(value.canvas().getSeries())));
    if (java.util.Objects.equals(key, activeStudyKey)) {
      if (context == null) setComposerInputEnabled(false);
      activeStudyContext = context;
      if (currentDraft != null && !currentDraft.context().equals(context)) {
        currentDraft.updateContext(context);
        updateCaseHeader(context);
        refreshAll();
      }
      return;
    }

    cancelKeyImagePreview();
    persistCurrentDraft();
    if (pendingCapture != null && !pendingCapture.studyKey().equals(key)) {
      pendingCapture = null;
      warnLater(CAPTURE_DISCARDED_MESSAGE);
    }
    activeStudyKey = key;
    readTimer.selectStudy(key);
    lumbarLevels.clear();
    activeStudyContext = context;
    long generation = ++studyLoadGeneration;
    currentDraft = null;
    refreshAstraButton();
    aiReview.study(null, null, null);
    composeScrollPosition.selectStudy(key);
    updateCaseHeader(context);
    refreshAll();
    refreshAiReports();
    if (markingMode != null) {
      markingMode.showMarks();
      updateMarkingControls();
    }
    if (chordMode != null) chordMode.showLine();
    setComposerInputEnabled(false);
    if (context == null) {
      localSaveLabel.setText(idleSaveText());
      composeScrollPosition.restorePosition();
      return;
    }
    Optional<ReportDraft> open = drafts.get(key);
    if (open.isPresent()) {
      activateDraft(open.get(), context);
      return;
    }
    localSaveLabel.setText("Loading local draft…");
    caseRecorder
        .load(key)
        .whenComplete(
            (saved, error) ->
                GuiExecutor.execute(
                    () -> {
                      if (recorderDisposed || generation != studyLoadGeneration) return;
                      ReportDraft draft =
                          saved != null && saved.isPresent()
                              ? saved.get().draft()
                              : new ReportDraft(activeStudyContext);
                      if (saved != null && saved.isPresent()) {
                        TrainingCaseStore.RestoredCase restored = saved.get();
                        try {
                          draftExamTemplates.put(key, ExamTemplate.valueOf(restored.exam()));
                        } catch (IllegalArgumentException ignored) {
                          // Unknown templates are restored using the current study description.
                        }
                        draftEditorStates.put(key, restored.editorState());
                      }
                      // A draft whose saved copy could not be read cannot be saved locally either.
                      drafts.put(key, draft, error != null);
                      activateDraft(draft, activeStudyContext);
                      localSaveLabel.setText(
                          error != null
                              ? "Local draft could not be restored — previous file preserved"
                              : saved.isPresent()
                                  ? "Local draft restored"
                                  : "Local training capture ready");
                      if (error != null) {
                        LOGGER.warn("Local draft could not be restored: {}", diagnostic(error));
                        showWarning(
                            "The saved draft for this study could not be restored. It has been"
                                + " preserved, but changes made now cannot be saved locally until"
                                + " it is repaired.");
                      } else if (saved.isPresent() && saved.get().missingKeyImages() > 0) {
                        int missing = saved.get().missingKeyImages();
                        localSaveLabel.setText("Local draft restored — key images missing");
                        showWarning(
                            missing
                                + (missing == 1 ? " saved key image" : " saved key images")
                                + " for this study could not be restored because the image file"
                                + " is missing or damaged. The rest of the draft was restored and"
                                + " a backup of the previous record was kept; recapture the image"
                                + " if it is still needed.");
                      }
                    }));
  }

  private void updateCaseHeader(CaseContext context) {
    patientLabel.setText(context == null ? "No active DICOM study" : context.patientDisplayName());
    examLabel.setText(context == null ? "Select an image to begin" : context.examTitle());
    accessionLabel.setText(
        context == null
            ? " "
            : context.accessionNumber().isBlank()
                ? "Accession not available"
                : "Accession: " + context.accessionNumber());
  }

  private void activateDraft(ReportDraft draft, CaseContext context) {
    updatingTrainingState = true;
    try {
      setComposerInputEnabled(true);
      currentDraft = draft;
      refreshAstraButton();
      draft.updateContext(context);
      editingFindingId = null;
      pendingGenericInput = false;
      spineForms.values().forEach(SpineFormPanel::clearSelections);
      spineForms.values().forEach(form -> form.shortcuts().pin(null));
      chordGrammars.values().forEach(ChordGrammar::reset);
      if (chordMode != null) chordMode.showLine();
      shoulderForm.shortcuts().pin(null);
      shoulderForm.clearSelections();
      kneeForm.clearSelections();
      brainForm.clearSelections();
      wristForm.clearSelections();
      handForm.clearSelections();
      ankleForm.clearSelections();
      hipForm.clearSelections();
      ExamTemplate template =
          draftExamTemplates.computeIfAbsent(
              context.draftKey(),
              ignored ->
                  inboxTemplates.getOrDefault(
                      AiReports.hash(context.draftKey()),
                      MriFindingCatalog.inferExam(context.examTitle())
                          .orElse(MriFindingCatalog.defaultExam())));
      selectExamTemplate(template);
      saveFindingButton.setText("Add");
      saveFindingButton.setIcon(ResourceUtil.getIcon(ActionIcon.PLUS));
      cancelEditButton.setVisible(false);
      JsonNode editorState = draftEditorStates.get(context.draftKey());
      restoreEditorState(editorState);
      aiReview.study(
          context.draftKey(),
          template,
          editorState == null ? null : editorState.path("astraReviews"));
      refreshAiReports();
      refreshAll();
      // Undo must not reach back into the previous study's text.
      ComposerTextEditing.forgetHistoryWithin(this);
      refreshCaptureViewports();
      localSaveLabel.setText("Saved locally");
    } finally {
      updatingTrainingState = false;
    }
    composeScrollPosition.restorePosition();
    if (pendingCapture != null && pendingCapture.studyKey().equals(context.draftKey())) {
      PendingCapture queued = pendingCapture;
      pendingCapture = null;
      SwingUtilities.invokeLater(
          () -> {
            if (currentDraft == draft) {
              captureKeyImage(queued.capture());
            } else {
              showWarning(CAPTURE_DISCARDED_MESSAGE);
            }
          });
    }
  }

  private record PendingCapture(String studyKey, DicomContextReader.CapturedView capture) {}

  private void setComposerInputEnabled(boolean enabled) {
    if (enabled) {
      suspendedInputs.forEach(Component::setEnabled);
      suspendedInputs.clear();
    } else if (suspendedInputs.isEmpty()) {
      spineForms.values().forEach(form -> form.shortcuts().reset());
      shoulderForm.shortcuts().reset();
      suspendComposerInput(views.component());
    }
  }

  private void suspendComposerInput(Component component) {
    if (component == aiReview)
      return; // Folder and worklist controls also work without an active study.
    suspendedInputs.put(component, component.isEnabled());
    component.setEnabled(false);
    if (component instanceof java.awt.Container container) {
      for (Component child : container.getComponents()) suspendComposerInput(child);
    }
  }

  private void saveFinding() {
    if (!requireActiveDraft()) {
      return;
    }
    try {
      if (editingFindingId == null) {
        FindingEntry finding =
            FindingEntry.create(
                findingText.getText(), impressionText.getText(), includeInImpression.isSelected());
        currentDraft.addFinding(finding);
        pendingGenericInput = false;
        refreshAll();
        findingList.setSelectedValue(finding, true);
      } else {
        FindingEntry existing = selectedFindingById(editingFindingId);
        if (existing != null) {
          FindingEntry replacement =
              existing.withText(
                  findingText.getText(),
                  impressionText.getText(),
                  includeInImpression.isSelected());
          currentDraft.replaceFinding(editingFindingId, replacement);
        }
        cancelFindingEdit();
      }
    } catch (IllegalArgumentException error) {
      showWarning(error.getMessage());
    }
  }

  private void reportInstructionsChanged() {
    if (updatingReportInstructions || currentDraft == null) {
      return;
    }
    currentDraft.setReportInstructions(reportInstructions.getText());
    schedulePreviewRefresh();
    scheduleDraftSave();
  }

  private void schedulePreviewRefresh() {
    previewRefreshTimer.restart();
  }

  private void saveSpineFindings(SpineFormPanel form) {
    if (!requireActiveDraft()) {
      return;
    }
    synchronizeSpineFindings(form, true, true);
  }

  private void saveShoulderFindings() {
    if (!requireActiveDraft()) {
      return;
    }
    synchronizeShoulderFindings(true, true);
  }

  private void saveKneeFindings() {
    if (!requireActiveDraft()) {
      return;
    }
    synchronizeKneeFindings(true, true);
  }

  private void saveBrainFindings() {
    if (!requireActiveDraft()) {
      return;
    }
    synchronizeBrainFindings(true, true);
  }

  private void saveWristFindings() {
    if (!requireActiveDraft()) {
      return;
    }
    synchronizeWristFindings(true, true);
  }

  private void saveHandFindings() {
    if (!requireActiveDraft()) {
      return;
    }
    synchronizeHandFindings(true, true);
  }

  private void saveAnkleFindings() {
    if (!requireActiveDraft()) {
      return;
    }
    synchronizeAnkleFindings(true, true);
  }

  private void saveHipFindings() {
    if (!requireActiveDraft()) {
      return;
    }
    synchronizeHipFindings(true, true);
  }

  private void savePendingStructuredFindings() {
    Optional<SpineRegion> region = selectedSpineRegion();
    if (updatingTrainingState || currentDraft == null || editingFindingId != null) {
      return;
    }
    if (region.isPresent()) {
      synchronizeSpineFindings(spineForms.get(region.get()), false, false);
    } else if (selectedExamTemplate() == ExamTemplate.SHOULDER) {
      synchronizeShoulderFindings(false, false);
    } else if (selectedExamTemplate() == ExamTemplate.KNEE) {
      synchronizeKneeFindings(false, false);
    } else if (selectedExamTemplate() == ExamTemplate.BRAIN) {
      synchronizeBrainFindings(false, false);
    } else if (selectedExamTemplate() == ExamTemplate.WRIST) {
      synchronizeWristFindings(false, false);
    } else if (selectedExamTemplate() == ExamTemplate.HAND) {
      synchronizeHandFindings(false, false);
    } else if (selectedExamTemplate() == ExamTemplate.ANKLE) {
      synchronizeAnkleFindings(false, false);
    } else if (selectedExamTemplate() == ExamTemplate.HIP) {
      synchronizeHipFindings(false, false);
    }
  }

  private void reportKeptEdits(StructuredFindingDraftTracker.SyncResult result) {
    if (result.keptEdits().isEmpty()) {
      return;
    }
    String findings =
        result.keptEdits().stream()
            .map(FindingEntry::findingText)
            .collect(Collectors.joining(" | "));
    statusLabel.setText("Kept your edited wording; form changes were not applied to: " + findings);
    statusLabel.setToolTipText(findings);
  }

  private boolean synchronizeSpineFindings(
      SpineFormPanel form, boolean warnWhenEmpty, boolean clearAfterSave) {
    var result = spineFindingTracker.synchronize(currentDraft, form.selection());
    reportKeptEdits(result);
    if (!result.hasFindings()) {
      if (warnWhenEmpty) {
        showWarning("Select at least one " + form.region().formLabel() + " finding.");
      }
      if (result.changed()) {
        refreshAll();
      }
      return false;
    }

    if (clearAfterSave) {
      spineFindingTracker.finalizeSelection(currentDraft, form.region());
      form.clearSelections();
    }
    if (result.changed()) {
      refreshAll();
    }
    if ((warnWhenEmpty || clearAfterSave) && result.lastFinding() != null) {
      findingList.setSelectedValue(result.lastFinding(), true);
    }
    return true;
  }

  private boolean synchronizeShoulderFindings(boolean warnWhenEmpty, boolean clearAfterSave) {
    var result = shoulderFindingTracker.synchronize(currentDraft, shoulderForm.selection());
    reportKeptEdits(result);
    if (!result.hasFindings()) {
      if (warnWhenEmpty) {
        showWarning("Select at least one shoulder finding.");
      }
      if (result.changed()) {
        refreshAll();
      }
      return false;
    }

    if (clearAfterSave) {
      shoulderFindingTracker.finalizeSelection(currentDraft, ExamTemplate.SHOULDER);
      shoulderForm.clearSelections();
    }
    if (result.changed()) {
      refreshAll();
    }
    if ((warnWhenEmpty || clearAfterSave) && result.lastFinding() != null) {
      findingList.setSelectedValue(result.lastFinding(), true);
    }
    return true;
  }

  private boolean synchronizeKneeFindings(boolean warnWhenEmpty, boolean clearAfterSave) {
    var result = kneeFindingTracker.synchronize(currentDraft, kneeForm.selection());
    reportKeptEdits(result);
    if (!result.hasFindings()) {
      if (warnWhenEmpty) {
        showWarning("Select at least one knee finding.");
      }
      if (result.changed()) {
        refreshAll();
      }
      return false;
    }

    if (clearAfterSave) {
      kneeFindingTracker.finalizeSelection(currentDraft, ExamTemplate.KNEE);
      kneeForm.clearSelections();
    }
    if (result.changed()) {
      refreshAll();
    }
    if ((warnWhenEmpty || clearAfterSave) && result.lastFinding() != null) {
      findingList.setSelectedValue(result.lastFinding(), true);
    }
    return true;
  }

  private boolean synchronizeBrainFindings(boolean warnWhenEmpty, boolean clearAfterSave) {
    var result = brainFindingTracker.synchronize(currentDraft, brainForm.selection());
    reportKeptEdits(result);
    if (!result.hasFindings()) {
      if (warnWhenEmpty) {
        showWarning("Select at least one brain finding.");
      }
      if (result.changed()) {
        refreshAll();
      }
      return false;
    }

    if (clearAfterSave) {
      brainFindingTracker.finalizeSelection(currentDraft, ExamTemplate.BRAIN);
      brainForm.clearSelections();
    }
    if (result.changed()) {
      refreshAll();
    }
    if ((warnWhenEmpty || clearAfterSave) && result.lastFinding() != null) {
      findingList.setSelectedValue(result.lastFinding(), true);
    }
    return true;
  }

  private boolean synchronizeWristFindings(boolean warnWhenEmpty, boolean clearAfterSave) {
    var result = wristFindingTracker.synchronize(currentDraft, wristForm.selection());
    reportKeptEdits(result);
    if (!result.hasFindings()) {
      if (warnWhenEmpty) {
        showWarning("Select at least one wrist finding.");
      }
      if (result.changed()) {
        refreshAll();
      }
      return false;
    }

    if (clearAfterSave) {
      wristFindingTracker.finalizeSelection(currentDraft, ExamTemplate.WRIST);
      wristForm.clearSelections();
    }
    if (result.changed()) {
      refreshAll();
    }
    if ((warnWhenEmpty || clearAfterSave) && result.lastFinding() != null) {
      findingList.setSelectedValue(result.lastFinding(), true);
    }
    return true;
  }

  private boolean synchronizeHandFindings(boolean warnWhenEmpty, boolean clearAfterSave) {
    var result = handFindingTracker.synchronize(currentDraft, handForm.selection());
    reportKeptEdits(result);
    if (!result.hasFindings()) {
      if (warnWhenEmpty) {
        showWarning("Select at least one hand finding.");
      }
      if (result.changed()) {
        refreshAll();
      }
      return false;
    }

    if (clearAfterSave) {
      handFindingTracker.finalizeSelection(currentDraft, ExamTemplate.HAND);
      handForm.clearSelections();
    }
    if (result.changed()) {
      refreshAll();
    }
    if ((warnWhenEmpty || clearAfterSave) && result.lastFinding() != null) {
      findingList.setSelectedValue(result.lastFinding(), true);
    }
    return true;
  }

  private boolean synchronizeAnkleFindings(boolean warnWhenEmpty, boolean clearAfterSave) {
    var result = ankleFindingTracker.synchronize(currentDraft, ankleForm.selection());
    reportKeptEdits(result);
    if (!result.hasFindings()) {
      if (warnWhenEmpty) {
        showWarning("Select at least one ankle finding.");
      }
      if (result.changed()) {
        refreshAll();
      }
      return false;
    }

    if (clearAfterSave) {
      ankleFindingTracker.finalizeSelection(currentDraft, ExamTemplate.ANKLE);
      ankleForm.clearSelections();
    }
    if (result.changed()) {
      refreshAll();
    }
    if ((warnWhenEmpty || clearAfterSave) && result.lastFinding() != null) {
      findingList.setSelectedValue(result.lastFinding(), true);
    }
    return true;
  }

  private boolean synchronizeHipFindings(boolean warnWhenEmpty, boolean clearAfterSave) {
    var result = hipFindingTracker.synchronize(currentDraft, hipForm.selection());
    reportKeptEdits(result);
    if (!result.hasFindings()) {
      if (warnWhenEmpty) {
        showWarning("Select at least one hip finding.");
      }
      if (result.changed()) {
        refreshAll();
      }
      return false;
    }

    if (clearAfterSave) {
      hipFindingTracker.finalizeSelection(currentDraft, ExamTemplate.HIP);
      hipForm.clearSelections();
    }
    if (result.changed()) {
      refreshAll();
    }
    if ((warnWhenEmpty || clearAfterSave) && result.lastFinding() != null) {
      findingList.setSelectedValue(result.lastFinding(), true);
    }
    return true;
  }

  static FindingEntry structuredSpineFinding(GeneratedFinding finding) {
    return StructuredFindingDraftTracker.createEntry(finding);
  }

  private void editSelectedFinding() {
    FindingEntry selected = findingList.getSelectedValue();
    if (selected == null) {
      return;
    }
    editingFindingId = selected.id();
    findingText.setText(selected.findingText());
    impressionText.setText(selected.impressionText());
    ComposerTextEditing.forgetHistory(findingText);
    ComposerTextEditing.forgetHistory(impressionText);
    includeInImpression.setSelected(selected.includeInImpression());
    impressionText.setEnabled(selected.includeInImpression());
    saveFindingButton.setText("Update");
    saveFindingButton.setIcon(ResourceUtil.getIcon(ActionIcon.DRAW_TEXT));
    saveFindingButton.setToolTipText("Update the selected finding");
    cancelEditButton.setVisible(true);
    structuredFormMode = false;
    pendingGenericInput = false;
    updateFindingBuilderVisibility();
    scheduleDraftSave();
  }

  private void cancelFindingEdit() {
    editingFindingId = null;
    saveFindingButton.setText("Add");
    saveFindingButton.setIcon(ResourceUtil.getIcon(ActionIcon.PLUS));
    saveFindingButton.setToolTipText("Add finding to the current study");
    cancelEditButton.setVisible(false);
    structuredFormMode = selectedExamHasStructuredForm();
    applyCatalogPhrase();
    updateFindingBuilderVisibility();
    refreshAll();
  }

  private void removeSelectedFinding() {
    FindingEntry selected = findingList.getSelectedValue();
    if (currentDraft != null && selected != null) {
      currentDraft.removeFinding(selected.id());
      if (selected.id().equals(editingFindingId)) {
        cancelFindingEdit();
      }
      refreshAll();
    }
  }

  private void moveSelectedFinding(int direction) {
    FindingEntry selected = findingList.getSelectedValue();
    if (currentDraft != null && selected != null) {
      currentDraft.moveFinding(selected.id(), direction);
      refreshAll();
      findingList.setSelectedValue(selected, true);
    }
  }

  private void captureKeyImage() {
    captureKeyImage(
        selectedCaptureSelection(),
        "Choose a viewport containing a DICOM image before capturing a key image.");
  }

  private void captureKeyImage(int viewportNumber) {
    captureKeyImage(
        captureSelectionForViewport(viewportNumber),
        "Viewport " + viewportNumber + " does not contain a DICOM image.");
  }

  private void captureKeyImage(Optional<Selection> selection, String missingSelectionMessage) {
    cancelKeyImagePreview();
    if (selection.isEmpty() || !selection.get().context().hasStudy()) {
      showWarning(missingSelectionMessage);
      return;
    }
    CaseContext capturedStudy = selection.get().context();
    if (activeStudyKey != null && !activeStudyKey.equals(capturedStudy.draftKey())) {
      // Key images belong to the study being reported; capturing never switches studies.
      showWarning(
          "This viewport shows a different study ("
              + studyLabel(capturedStudy)
              + ") than the one you are reporting ("
              + (activeStudyContext == null ? "current study" : studyLabel(activeStudyContext))
              + ").\nKey images can only be captured from the study being reported."
              + " Nothing was captured.");
      return;
    }
    synchronizeStudy(selection);
    DicomContextReader.CapturedView capture;
    try {
      capture = selection.get().capture();
    } catch (RuntimeException error) {
      reportCaptureFailure(error);
      return;
    }
    if (currentDraft == null) {
      pendingCapture = new PendingCapture(selection.get().context().draftKey(), capture);
      localSaveLabel.setText("Loading local draft for captured image…");
      return;
    }
    captureKeyImage(capture);
  }

  private void captureKeyImage(DicomContextReader.CapturedView capture) {
    InteractionRecorder.record("key_image", Map.of());
    // Cancel before opening the annotation dialog, which runs its own Swing event loop.
    cancelKeyImagePreview();
    persistCurrentDraft();
    ReportDraft capturedDraft = currentDraft;
    FindingEntry selectedFinding = findingList.getSelectedValue();
    String linkSource = "selected_finding";
    if (selectedFinding == null && !capturedDraft.findings().isEmpty()) {
      selectedFinding = capturedDraft.findings().getLast();
      linkSource = "last_finding_suggestion";
    }
    if (selectedFinding == null) linkSource = "unlinked";
    String findingId = selectedFinding == null ? "" : selectedFinding.id();
    String caption = selectedFinding == null ? "" : selectedFinding.findingText();
    KeyImageCapture keyImage;
    try {
      AnnotationResult annotation = ArrowAnnotationDialog.showDialog(this, capture.image());
      if (!annotation.accepted()) return;
      keyImage =
          KeyImageCapture.createWithArrows(
              capture, annotation.placements(), caption, findingId, linkSource);
    } catch (RuntimeException error) {
      reportCaptureFailure(error);
      return;
    }
    capturedDraft.addKeyImage(keyImage);
    if (capturedDraft == currentDraft) {
      refreshAll();
      keyImageList.setSelectedValue(keyImage, true);
      previewCapturedKeyImage();
      persistCurrentDraft();
    } else {
      String key = capturedDraft.context().draftKey();
      saveSnapshot(
          TrainingCaseSnapshot.capture(
              capturedDraft, draftExamTemplates.get(key).name(), draftEditorStates.get(key)));
    }
  }

  private void previewCapturedKeyImage() {
    cancelKeyImagePreview();
    // Side by side, the new key image is already in view; only tabs flash it briefly.
    if (views.mode() == ComposerViewLayout.Mode.COLUMNS) return;
    views.show(ComposerViewLayout.KEY_IMAGES);
    Timer timer =
        new Timer(
            2000,
            event -> {
              // A queued callback from an earlier capture must not end a newer preview.
              if (event.getSource() != keyImagePreviewTimer) return;
              cancelKeyImagePreview();
              if (views.component().isShowing()
                  && views.isEnabledAt(ComposerViewLayout.COMPOSE)
                  && views.selectedView() == ComposerViewLayout.KEY_IMAGES) {
                views.show(ComposerViewLayout.COMPOSE);
              }
            });
    timer.setRepeats(false);
    keyImagePreviewTimer = timer;
    timer.start();
  }

  private void cancelKeyImagePreview() {
    if (keyImagePreviewTimer != null) {
      keyImagePreviewTimer.stop();
      keyImagePreviewTimer = null;
    }
  }

  private Optional<Selection> captureSelectionForViewport(int viewportNumber) {
    refreshCaptureViewports();
    for (int index = 0; index < captureViewportCombo.getItemCount(); index++) {
      CaptureViewport viewport = captureViewportCombo.getItemAt(index);
      if (viewport.viewportNumber() == viewportNumber) {
        captureViewportCombo.setSelectedIndex(index);
        return DicomContextReader.fromVisible(viewport.canvas());
      }
    }
    return Optional.empty();
  }

  private Optional<Selection> selectedCaptureSelection() {
    CaptureViewport viewport =
        captureViewportCombo.getSelectedItem() instanceof CaptureViewport selected
            ? selected
            : null;
    if (viewport == null) {
      refreshCaptureViewports();
      if (!(captureViewportCombo.getSelectedItem() instanceof CaptureViewport refreshed)) {
        return Optional.empty();
      }
      viewport = refreshed;
    }
    return DicomContextReader.fromVisible(viewport.canvas());
  }

  private void refreshCaptureViewports() {
    lumbarLevels.refreshOverlay();
    DefaultView2d<DicomImageElement> previousCanvas =
        captureViewportCombo.getSelectedItem() instanceof CaptureViewport viewport
            ? viewport.canvas()
            : null;
    List<ViewportCanvas> viewports = DicomContextReader.visibleCanvases();
    List<DefaultView2d<DicomImageElement>> availableCanvases =
        viewports.stream().map(ViewportCanvas::canvas).toList();
    DefaultView2d<DicomImageElement> selectedCanvas =
        DicomContextReader.selected().map(Selection::canvas).orElse(null);
    DefaultView2d<DicomImageElement> preferredCanvas =
        preferredCaptureCanvas(
            availableCanvases,
            previousCanvas,
            lastInteractedCanvas,
            lastActiveCanvas,
            selectedCanvas);

    List<CaptureViewport> existingViewports = new ArrayList<>();
    for (int index = 0; index < captureViewportCombo.getItemCount(); index++) {
      existingViewports.add(captureViewportCombo.getItemAt(index));
    }
    if (sameViewportConfiguration(existingViewports, viewports)) {
      captureButton.setEnabled(currentDraft != null && !existingViewports.isEmpty());
      captureViewportCombo.repaint();
      updateCaptureViewportTooltip();
      return;
    }

    captureViewportCombo.removeAllItems();
    CaptureViewport preferred = null;
    for (ViewportCanvas viewport : viewports) {
      CaptureViewport choice = new CaptureViewport(viewport.viewportNumber(), viewport.canvas());
      captureViewportCombo.addItem(choice);
      if (choice.canvas() == preferredCanvas) {
        preferred = choice;
      }
    }
    if (preferred != null) {
      captureViewportCombo.setSelectedItem(preferred);
    }
    captureButton.setEnabled(currentDraft != null && captureViewportCombo.getItemCount() > 0);
    updateCaptureViewportTooltip();
  }

  static boolean sameViewportConfiguration(
      List<CaptureViewport> existingViewports, List<ViewportCanvas> visibleViewports) {
    if (existingViewports.size() != visibleViewports.size()) {
      return false;
    }
    for (int index = 0; index < existingViewports.size(); index++) {
      CaptureViewport existing = existingViewports.get(index);
      ViewportCanvas visible = visibleViewports.get(index);
      if (existing.viewportNumber() != visible.viewportNumber()
          || existing.canvas() != visible.canvas()) {
        return false;
      }
    }
    return true;
  }

  static DefaultView2d<DicomImageElement> preferredCaptureCanvas(
      List<DefaultView2d<DicomImageElement>> availableCanvases,
      DefaultView2d<DicomImageElement> previousCanvas,
      DefaultView2d<DicomImageElement> lastInteractedCanvas,
      DefaultView2d<DicomImageElement> lastActiveCanvas,
      DefaultView2d<DicomImageElement> selectedCanvas) {
    if (containsCanvas(availableCanvases, previousCanvas)) {
      return previousCanvas;
    }
    if (containsCanvas(availableCanvases, lastInteractedCanvas)) {
      return lastInteractedCanvas;
    }
    if (containsCanvas(availableCanvases, lastActiveCanvas)) {
      return lastActiveCanvas;
    }
    if (containsCanvas(availableCanvases, selectedCanvas)) {
      return selectedCanvas;
    }
    return availableCanvases.isEmpty() ? null : availableCanvases.getFirst();
  }

  private static boolean containsCanvas(
      List<DefaultView2d<DicomImageElement>> availableCanvases,
      DefaultView2d<DicomImageElement> candidate) {
    return candidate != null && availableCanvases.stream().anyMatch(canvas -> canvas == candidate);
  }

  private void updateCaptureViewportTooltip() {
    Object selected = captureViewportCombo.getSelectedItem();
    captureViewportCombo.setToolTipText(selected == null ? null : selected.toString());
  }

  private void updateKeyImageCaption() {
    KeyImageCapture selected = keyImageList.getSelectedValue();
    if (selected != null) {
      selected.setCaption(keyImageCaption.getText());
      refreshAll();
      keyImageList.setSelectedValue(selected, true);
    }
  }

  private void refreshFindingLink() {
    updatingFindingLink = true;
    try {
      keyImageFinding.removeAllItems();
      keyImageFinding.addItem(new FindingLinkChoice("", "Unlinked"));
      KeyImageCapture image = keyImageList.getSelectedValue();
      if (currentDraft != null) {
        for (FindingEntry finding : currentDraft.findings()) {
          FindingLinkChoice choice = new FindingLinkChoice(finding.id(), finding.findingText());
          keyImageFinding.addItem(choice);
          if (image != null && finding.id().equals(image.findingId()))
            keyImageFinding.setSelectedItem(choice);
        }
      }
      keyImageFinding.setEnabled(image != null);
    } finally {
      updatingFindingLink = false;
    }
  }

  private void updateFindingLink() {
    if (updatingFindingLink || currentDraft == null) return;
    KeyImageCapture image = keyImageList.getSelectedValue();
    if (image != null && keyImageFinding.getSelectedItem() instanceof FindingLinkChoice choice) {
      KeyImageCapture replacement =
          image.withFindingLink(choice.id(), choice.id().isBlank() ? "unlinked" : "user_selected");
      currentDraft.replaceKeyImage(image.id(), replacement);
      refreshAll();
      keyImageList.setSelectedValue(replacement, true);
    }
  }

  private record FindingLinkChoice(String id, String text) {
    @Override
    public String toString() {
      return text;
    }
  }

  private void removeSelectedKeyImage() {
    KeyImageCapture selected = keyImageList.getSelectedValue();
    if (currentDraft != null && selected != null) {
      currentDraft.removeKeyImage(selected.id());
      refreshAll();
    }
  }

  private void copyReportText() {
    if (!requireActiveDraft()) {
      return;
    }
    String text = reportBody(currentDraft.snapshot());
    Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(text), null);
    InteractionRecorder.record("report_copied", Map.of("chars", text.length()));
    statusLabel.setText("Report text copied to the clipboard.");
  }

  private void chooseOutputDirectory() {
    if (!requireActiveDraft()) return;
    chooseOutputDirectory(
        activeStudyKey,
        activeSelection().flatMap(value -> LocalImportDirectory.find(value.canvas().getSeries())));
  }

  private Optional<Destination> chooseOutputDirectory(
      String studyKey, Optional<Path> importDirectory) {
    Path initial =
        transcriptionDestination
            .resolve(studyKey, importDirectory)
            .map(
                destination ->
                    destination.automatic()
                        ? destination.directory().getParent()
                        : destination.directory())
            .orElse(lastChosenOutputDirectory);
    SystemFileChooser chooser = new SystemFileChooser(initial == null ? "" : initial.toString());
    chooser.setDialogTitle("Choose Transcription Folder");
    chooser.setFileSelectionMode(SystemFileChooser.DIRECTORIES_ONLY);
    chooser.setMultiSelectionEnabled(false);
    if (chooser.showOpenDialog(this) == SystemFileChooser.APPROVE_OPTION) {
      File selected = chooser.getSelectedFile();
      if (selected != null) {
        lastChosenOutputDirectory = selected.toPath().toAbsolutePath().normalize();
        transcriptionDestination.choose(studyKey, importDirectory, lastChosenOutputDirectory);
        WProperties persistence = GuiUtils.getUICore().getLocalPersistence();
        persistence.setProperty(OUTPUT_DIRECTORY_KEY, lastChosenOutputDirectory.toString());
        updateOutputDirectory(
            activeStudyKey,
            activeSelection()
                .flatMap(value -> LocalImportDirectory.find(value.canvas().getSeries())));
        return transcriptionDestination.resolve(studyKey, importDirectory);
      }
    }
    return Optional.empty();
  }

  private void exportPacket() {
    if (!requireActiveDraft() || exportInProgress) return;
    savePendingStructuredFindings();
    if (pendingGenericInput) {
      showWarning(
          "Add or update the unfinished finding before completing this case. Your text is saved in the local draft.");
      return;
    }
    var unfilledBlank = reportQuickPhrases.focusFirstBlank();
    if (unfilledBlank.isPresent()) {
      views.show(ComposerViewLayout.COMPOSE);
      reportInstructions.scrollRectToVisible(
          new Rectangle(0, 0, reportInstructions.getWidth(), reportInstructions.getHeight()));
      reportQuickPhrases.focusFirstBlank();
      showWarning(
          "Fill or remove the bracketed detail "
              + unfilledBlank.get().raw()
              + " before exporting this case.");
      return;
    }
    draftSaveTimer.stop();
    TrainingCaseSnapshot snapshot = snapshotCurrentDraft();
    long completedEditGeneration = draftChangeGeneration;
    boolean normalLumbar =
        snapshot.packet().isEmpty() && selectedExamTemplate() == ExamTemplate.LUMBAR_SPINE;
    Optional<Selection> source =
        activeSelection().filter(value -> value.context().draftKey().equals(snapshot.studyKey()));
    TrainingCaseSnapshot completion =
        source.isPresent()
            ? snapshot.withSources(
                StudySourceInventory.collect(source.get().canvas().getSeries()),
                StudySourceInventory.hasStudyModel(source.get().canvas().getSeries())
                    ? "available_loaded_study"
                    : "anchor_series_only")
            : snapshot;
    ReportPacket packet = snapshot.packet();
    ExamTemplate historyExam = selectedExamTemplate();
    Optional<Path> importDirectory =
        source.flatMap(value -> LocalImportDirectory.find(value.canvas().getSeries()));
    Optional<Destination> selectedDestination =
        transcriptionDestination.resolve(snapshot.studyKey(), importDirectory);
    if (!normalLumbar && selectedDestination.isEmpty()) {
      selectedDestination = chooseOutputDirectory(snapshot.studyKey(), importDirectory);
      if (selectedDestination.isEmpty()) {
        saveSnapshot(snapshot);
        return;
      }
    }
    Destination destination = selectedDestination.orElse(null);
    exportInProgress = true;
    InteractionRecorder.record("case_export", Map.of("normal_lumbar", normalLumbar));
    exportButton.setEnabled(false);
    if (completion.studyKey().equals(activeStudyKey)) {
      localSaveLabel.setText("Saving annotation pass locally…");
      statusLabel.setText(
          normalLumbar ? "Completing normal case…" : "Building transcription packet...");
    }
    new SwingWorker<ExportCompletion, Void>() {
      @Override
      protected ExportCompletion doInBackground() throws Exception {
        ExportResult exported =
            normalLumbar
                ? null
                : packetExporter.export(packet, TranscriptionDestination.prepare(destination));
        instructionHistory.record(historyExam, packet.reportInstructions());
        if (exported != null) IMAGE_HISTORY.record(historyExam, packet);
        boolean recorded;
        try {
          caseRecorder.complete(completion).get();
          recorded = true;
        } catch (Exception error) {
          recorded = false;
        }
        return new ExportCompletion(exported, recorded);
      }

      @Override
      protected void done() {
        exportInProgress = false;
        exportButton.setEnabled(currentDraft != null);
        try {
          ExportCompletion result = get();
          if (result.exported() != null || result.recorded())
            readTimer.studyExported(completion.studyKey());
          boolean stillCurrent =
              completion.studyKey().equals(activeStudyKey)
                  && completedEditGeneration == draftChangeGeneration
                  && !draftSaveTimer.isRunning();
          if (stillCurrent) {
            localSaveLabel.setText(
                result.recorded()
                    ? "Annotation pass saved locally"
                    : "Local annotation save failed — draft retained");
          }
          if (result.exported() == null) {
            if (stillCurrent)
              statusLabel.setText(
                  result.recorded()
                      ? "Normal case completed locally."
                      : "Normal case could not be completed locally.");
            if (result.recorded()) showExportToast("✓ Normal case saved");
          } else {
            lastExportDirectory = result.exported().caseDirectory();
            openExportButton.setEnabled(true);
            if (stillCurrent)
              statusLabel.setText(
                  result.recorded()
                      ? "Packet exported; annotation pass saved locally."
                      : "Packet exported; local annotation save failed.");
            if (result.recorded()) {
              showExportToast("✓ Exported");
            } else {
              ComposerDialogSupport.showMessage(
                  ReportComposerTool.this,
                  "Transcription packet saved to:\n"
                      + result.exported().caseDirectory()
                      + "\nThe local training record could not be completed. Retry export to save it.",
                  BUTTON_NAME,
                  JOptionPane.WARNING_MESSAGE);
            }
          }
        } catch (Exception error) {
          saveSnapshot(snapshot);
          if (error.getCause() instanceof TranscriptionDestination.DirectoryUnavailableException) {
            if (completion.studyKey().equals(activeStudyKey)) {
              statusLabel.setText("Choose a writable transcription folder.");
              showWarning(
                  "The transcription folder could not be created or is not writable:\n"
                      + destination.directory()
                      + "\nChoose another folder to export this case. Your draft is saved.");
              Optional<Destination> replacement =
                  chooseOutputDirectory(snapshot.studyKey(), importDirectory);
              if (replacement.isPresent() && completion.studyKey().equals(activeStudyKey))
                exportPacket();
            } else {
              showWarning(
                  "The transcription folder was unavailable. The case remains a saved draft; reopen it and choose another folder to export.");
            }
          } else {
            LOGGER.warn("Transcription packet export failed: {}", diagnostic(error));
            showWarning(
                "The transcription packet could not be exported:\n"
                    + userMessage(error)
                    + "\nThe annotation pass remains a draft.");
            if (completion.studyKey().equals(activeStudyKey)) statusLabel.setText("Export failed.");
          }
        }
      }
    }.execute();
  }

  private record ExportCompletion(ExportResult exported, boolean recorded) {}

  private void openDicomFolder() {
    var initial = activeSelection().flatMap(s -> LocalImportDirectory.find(s.canvas().getSeries()));
    var chooser = new SystemFileChooser(initial.map(Path::toString).orElse(""));
    chooser.setDialogTitle("Open local DICOM folder");
    chooser.setFileSelectionMode(SystemFileChooser.DIRECTORIES_ONLY);
    chooser.setMultiSelectionEnabled(false);
    if (chooser.showOpenDialog(this) != SystemFileChooser.APPROVE_OPTION || recorderDisposed)
      return;
    File folder = chooser.getSelectedFile();
    if (folder == null) return;
    var explorer = GuiUtils.getUICore().getExplorerPlugin(DicomExplorer.NAME);
    if (explorer == null
        || !(explorer.getDataExplorerModel() instanceof DicomModel model)
        || !folder.isDirectory()
        || !folder.canRead()) {
      showWarning("Check that DICOM Explorer is available and the folder is readable.");
      return;
    }
    persistCurrentDraft();
    // The regular replace-all import clears the explorer. Add this folder to the current session.
    var task =
        new LoadLocalDicom(
            new File[] {folder},
            true,
            model,
            new PluginOpeningStrategy(OpeningViewer.ALL_PATIENTS, false),
            false);
    DicomModel.LOADING_EXECUTOR.execute(task);
  }

  private void showWorklist() {
    AstraWorklistPanel.show(
        this,
        inbox,
        astraQueue,
        activeStudyKey,
        new AstraWorklistPanel.Actions() {
          @Override
          public void load(
              AstraInbox.Import staged, Consumer<Boolean> finished, AstraQueue.Entry read) {
            openInboxStudy(staged, finished, read, false);
          }

          @Override
          public void loadQuietly(AstraInbox.Import staged, Consumer<Boolean> finished) {
            openInboxStudy(staged, finished, null, true);
          }

          @Override
          public void batch(Component parent, List<AstraInbox.Study> imported) {
            if (preparingAstra || recorderDisposed) {
              JOptionPane.showMessageDialog(
                  parent, "Finish the current preview before preparing a batch.");
              return;
            }
            var targets = batchTargets();
            if (!imported.isEmpty()) {
              targets = AstraBatch.importedTargets(targets, imported);
              if (targets.size() != imported.size()) {
                JOptionPane.showMessageDialog(
                    parent,
                    (imported.size() - targets.size())
                        + " imported studies could not be matched uniquely or have active requests. Check the worklist.");
                if (targets.isEmpty()) return;
              }
            }
            if (targets.isEmpty()) {
              JOptionPane.showMessageDialog(
                  parent,
                  "Import the MRI studies into Weasis first. Check for incomplete folders, duplicate studies or active requests.");
              return;
            }
            AstraBatchPanel.show(
                parent,
                new AstraBatch(AI_PACKET_ROOT, IMAGE_HISTORY, astraQueue),
                targets,
                aiReview.mode(),
                astraQueue,
                ReportComposerTool.this::openAiPacketFolder,
                !imported.isEmpty());
          }

          @Override
          public java.util.Set<String> loadedStudies() {
            return StudyStepper.loadedResearchStudies();
          }

          @Override
          public void open(String hash, AstraQueue.Entry read) {
            openWorklistStudy(hash, read);
          }
        });
  }

  private void openInboxStudy(
      AstraInbox.Import staged, Consumer<Boolean> finished, AstraQueue.Entry read, boolean quiet) {
    var explorer = GuiUtils.getUICore().getExplorerPlugin(DicomExplorer.NAME);
    if (recorderDisposed
        || explorer == null
        || !(explorer.getDataExplorerModel() instanceof DicomModel model)) {
      Thread.startVirtualThread(() -> AiPacketExporter.deleteRecursively(staged.folder()));
      finished.accept(false);
      if (!quiet) showWarning("DICOM Explorer is unavailable.");
      return;
    }
    if (!quiet) persistCurrentDraft();
    inboxTemplates.put(staged.study().hash(), staged.study().exam());
    var task =
        new LoadLocalDicom(
            new File[] {staged.folder().toFile()},
            true,
            model,
            new PluginOpeningStrategy(
                quiet ? OpeningViewer.NONE : OpeningViewer.ALL_PATIENTS, false),
            false) {
          @Override
          protected void done() {
            boolean loaded = false;
            try {
              super.done();
              loaded =
                  !isCancelled()
                      && Boolean.TRUE.equals(get())
                      && errors.get() == 0
                      && unsupported.get() == 0
                      && matchesInboxStudy(model, staged);
            } catch (InterruptedException interrupted) {
              Thread.currentThread().interrupt();
            } catch (ExecutionException | RuntimeException unavailable) {
              // Do not include paths or patient information in local intake errors.
            }
            finished.accept(loaded);
            if (!quiet && !recorderDisposed) {
              if (!loaded)
                showWarning(
                    "Could not verify the imported MRI against the inbox. Check the original folder and study before proceeding.");
              else {
                statusLabel.setText("MRI imported · Check exam and coverage in Weasis.");
                if (read != null) aiReview.selectRead(read);
              }
            }
          }
        };
    task.setImportDirectory(staged.origin());
    DicomModel.LOADING_EXECUTOR.execute(task);
  }

  static boolean matchesInboxStudy(DicomModel model, AstraInbox.Import staged) {
    var matches = new ArrayList<org.weasis.core.api.media.data.MediaSeriesGroup>();
    synchronized (model) {
      for (var patient :
          model.getChildren(org.weasis.core.api.media.data.MediaSeriesGroupNode.rootNode)) {
        for (var study : model.getChildren(patient)) {
          String uid = SourceDicomMetadata.text(Tag.StudyInstanceUID, study);
          if (!uid.isBlank() && AiReports.hash(uid).equals(staged.study().hash()))
            matches.add(study);
        }
      }
    }
    if (matches.size() != 1) return false;
    var actual = new LinkedHashMap<String, Integer>();
    for (var series : SequenceStepper.imageSeries(model, matches.getFirst())) {
      for (var image : series.copyOfMedias(null, null)) {
        if (!AstraStudy.mrStorage(SourceDicomMetadata.text(Tag.SOPClassUID, image, series)))
          continue;
        actual.merge(
            AiReports.hash(SourceDicomMetadata.text(Tag.SOPInstanceUID, image)), 1, Integer::sum);
      }
    }
    return actual.equals(staged.framesBySop());
  }

  private void openWorklistStudy(String hash, AstraQueue.Entry entry) {
    persistCurrentDraft();
    if ((activeStudyKey == null || !AiReports.hash(activeStudyKey).equals(hash))
        && !SequenceStepper.openResearchStudy(hash)) {
      showWarning("No unique study is available. Reopen the original DICOM folder.");
      return;
    }
    aiReview.selectRead(entry);
    views.show(ComposerViewLayout.AI_REVIEW);
  }

  private void queueChanged(AstraQueue.Entry entry) {
    if (recorderDisposed) return;
    refreshAstraButton();
    if (entry == null || !entry.matches(activeStudyKey)) return;
    if (entry.state() == AstraQueue.State.READY) refreshAiReports();
    if (entry.state() == AstraQueue.State.NO_KEY) showKeyHelp(AiProvider.OPENAI);
    if (entry.state() == AstraQueue.State.DENIED) {
      showWarning(
          "OpenAI denied access. Check the API key and model permissions before resuming the queue.");
    }
    statusLabel.setText("Astra research · " + entry.state().label);
  }

  private void inboxChanged() {
    if (inbox.needsCheck(activeStudyKey)) aiReview.invalidateEvidence();
    refreshAstraButton();
  }

  private void refreshAstraButton() {
    var active = astraQueue.active(activeStudyKey);
    boolean pending = inbox.needsCheck(activeStudyKey);
    astraAction.setEnabled(currentDraft != null && !preparingAstra && active == null && !pending);
    astraAction.putValue(
        Action.NAME,
        preparingAstra
            ? "Preparing MRI…"
            : active != null ? active.state().label : pending ? "Check worklist" : "Astra MRI…");
    var view = astraQueue.view();
    var rows = AstraWorklist.rows(inbox.view(), view, inbox::missing);
    var latest =
        rows.stream()
            .filter(r -> r.latest() != null && r.latest().matches(activeStudyKey))
            .findFirst();
    long queued = view.entries().stream().filter(e -> e.state().active()).count();
    aiReview.queueStatus(
        view.error() != null
            ? view.error()
            : (view.paused() ? "Queue paused" : "Research queue")
                + " · "
                + queued
                + " active · "
                + rows.stream().filter(AstraWorklist.Row::ready).count()
                + " to review"
                + (inbox.root() == null ? "" : " · " + inbox.ready() + " to import")
                + latest
                    .map(
                        r ->
                            "\nThis study · "
                                + r.latest().job().mode().label
                                + " · "
                                + r.status(r.latest()))
                    .orElse(""));
  }

  private void prepareAstra() {
    if (inbox.needsCheck(activeStudyKey)) {
      showWarning("Check this study in the worklist before preparing a read.");
      return;
    }
    Optional<Selection> selection = activeSelection();
    if (selection.isEmpty()
        || currentDraft == null
        || activeStudyKey == null
        || !activeStudyKey.equals(selection.get().context().studyInstanceUid())) {
      showWarning("Select a loaded MRI study first.");
      return;
    }
    var anchor = selection.get().canvas().getSeries();
    var exam = selectedExamTemplate();
    var mode = aiReview.mode();
    var collected = AiPacketSources.research(anchor, exam);
    if (collected.isEmpty()) {
      showWarning("No loaded MRI images were found.");
      return;
    }
    String studyKey = activeStudyKey;
    preparingAstra = true;
    refreshAstraButton();
    new SwingWorker<AstraStudy, Void>() {
      @Override
      protected AstraStudy doInBackground() throws IOException {
        return AstraStudy.prepare(
            collected.get(),
            AI_PACKET_ROOT,
            Clock.systemDefaultZone(),
            studyKey,
            mode,
            IMAGE_HISTORY.preferences(exam, studyKey));
      }

      @Override
      protected void done() {
        try {
          AstraStudy study = get();
          if (!sameStudy(studyKey, exam)) return;
          statusLabel.setText("Astra packet saved locally. Nothing sent.");
          var approval = study.approval(studyKey);
          var previous = astraQueue.prior(approval);
          if (!AstraPreview.confirm(
              ReportComposerTool.this,
              study,
              ReportComposerTool.this::openAiPacketFolder,
              previous,
              astraQueue.view())) return;
          if (!sameStudy(studyKey, exam)) {
            showWarning("Study or template changed. Nothing queued.");
            return;
          }
          // Capture the original series, not the selected canvas or the SwingWorker's pixel
          // buffers.
          enqueueAstra(approval, previous, anchor, exam);
        } catch (InterruptedException error) {
          Thread.currentThread().interrupt();
        } catch (ExecutionException error) {
          showWarning("Astra preparation failed. " + error.getCause().getMessage());
        } catch (IOException unavailable) {
          showWarning(unavailable.getMessage());
        } finally {
          preparingAstra = false;
          refreshAstraButton();
        }
      }
    }.execute();
  }

  private boolean sameStudy(String studyKey, ExamTemplate exam) {
    return !recorderDisposed
        && !inbox.needsCheck(studyKey)
        && currentDraft != null
        && studyKey.equals(activeStudyKey)
        && selectedExamTemplate() == exam
        && activeSelection()
            .filter(s -> studyKey.equals(s.context().studyInstanceUid()))
            .isPresent();
  }

  // A batch can include loaded exams that have never been selected in this Composer window.
  private List<AstraBatch.Target> batchTargets() {
    var targets = new ArrayList<AstraBatch.Target>();
    var explorer = GuiUtils.getUICore().getExplorerPlugin(DicomExplorer.NAME);
    if (!(explorer instanceof DicomExplorer dicom)) return List.of();
    var model = dicom.getDataExplorerModel();
    StudyStepper.uniqueStudies()
        .forEach(
            (hash, study) -> {
              String key = SourceDicomMetadata.text(Tag.StudyInstanceUID, study);
              String version = inbox.batchVersion(key);
              if (version == null || astraQueue.active(key) != null) return;
              var series = SequenceStepper.imageSeries(model, study);
              var mr =
                  series.stream()
                      .filter(
                          s -> {
                            var first = s.getMedia(MediaSeries.MEDIA_POSITION.FIRST, null, null);
                            return AstraStudy.mrStorage(
                                SourceDicomMetadata.text(Tag.SOPClassUID, first, s));
                          })
                      .toList();
              if (mr.isEmpty()) return;
              var exam =
                  draftExamTemplates.getOrDefault(
                      key,
                      inboxTemplates.getOrDefault(
                          hash, SequenceStepper.examOf(study).orElse(ExamTemplate.GENERAL)));
              var anchor = mr.getFirst();
              targets.add(
                  new AstraBatch.Target(
                      key,
                      exam,
                      version,
                      mr.stream().mapToInt(s -> s.size(null)).sum(),
                      () -> {
                        if (StudyStepper.uniqueStudies().get(hash) != study
                            || !version.equals(inbox.batchVersion(key))) return null;
                        return loadedAstraSource(key, exam, anchor, version);
                      }));
            });
    return targets;
  }

  private AiPacketSources.Collected loadedAstraSource(
      String key, ExamTemplate exam, MediaSeries<?> anchor, String version) {
    if (recorderDisposed
        || inbox.needsCheck(key)
        || !version.equals(inbox.importedVersion(key))
        || draftExamTemplates.getOrDefault(key, exam) != exam
        || !(anchor.getTagValue(TagW.ExplorerModel) instanceof DicomModel model)) return null;
    var study = model.getParent(anchor, DicomModel.study);
    if (study == null || !key.equals(SourceDicomMetadata.text(Tag.StudyInstanceUID, study, anchor)))
      return null;
    return AiPacketSources.research(anchor, exam).orElse(null);
  }

  private void enqueueAstra(
      AstraStudy.Approval approval,
      AstraQueue.Entry previous,
      MediaSeries<?> anchor,
      ExamTemplate exam)
      throws IOException {
    String key = approval.studyKey();
    String version = inbox.importedVersion(key);
    astraQueue.enqueue(
        approval,
        previous,
        () ->
            AstraBatch.onEdt(
                () ->
                    draftExamTemplates.get(key) == exam
                        ? loadedAstraSource(key, exam, anchor, version)
                        : null),
        version);
  }

  private void exportAiPacket() {
    Optional<Selection> selection = activeSelection();
    if (selection.isEmpty()) {
      showWarning("Open a study before building an AI packet.");
      return;
    }
    CaseContext context = selection.get().context();
    String examTitle =
        context.studyDescription().isBlank()
            ? selectedExamTemplate().toString()
            : context.studyDescription();
    Optional<AiPacketSources.Collected> collected =
        AiPacketSources.collect(
            selection.get().canvas().getSeries(), selectedExamTemplate(), examTitle);
    if (collected.isEmpty() || collected.get().series().isEmpty()) {
      showWarning("This study has no loaded images to package.");
      return;
    }
    AiPacketPlan plan =
        AiPacketPlan.build(
                collected.get().study(),
                collected.get().series(),
                lumbarLevels.discLevels(context.studyInstanceUid()))
            .withMarks(aiMarks.forStudy(context.draftKey()));
    if (plan.series().isEmpty()) {
      showWarning(
          "None of the loaded series can go in an AI packet (all were localizers or captures).");
      return;
    }
    String studyKey = context.draftKey();
    aiPacketButton.setEnabled(false);
    InteractionRecorder.record("ai_packet_built", Map.of("images", plan.imageCount()));
    statusLabel.setText("Building AI packet (" + plan.imageCount() + " images)…");
    new SwingWorker<AiPacketExporter.Result, Void>() {
      @Override
      protected AiPacketExporter.Result doInBackground() throws IOException {
        AiPacketExporter.Result result =
            AiPacketExporter.export(plan, AI_PACKET_ROOT, Clock.systemDefaultZone());
        try {
          AiReports.link(AI_PACKET_ROOT, studyKey, result.directory());
        } catch (IOException e) {
          // The packet is still usable; only its answer buttons would be missing.
        }
        return result;
      }

      @Override
      protected void done() {
        aiPacketButton.setEnabled(true);
        try {
          showAiPacketResult(get());
        } catch (InterruptedException error) {
          Thread.currentThread().interrupt();
        } catch (ExecutionException error) {
          statusLabel.setText("The AI packet could not be written.");
          showWarning("The AI packet could not be written: " + error.getCause().getMessage());
        }
      }
    }.execute();
  }

  private void showAiPacketResult(AiPacketExporter.Result result) {
    statusLabel.setText("AI packet written locally; nothing was sent.");
    String message =
        String.format(
            Locale.ROOT,
            "Wrote %d images and the request a vision model would receive. Nothing was sent.%n"
                + "Estimated input: about %,d tokens.%s%s%n%n%s",
            result.imageCount(),
            result.imageTokens() + result.textTokens(),
            result.skipped().isEmpty()
                ? ""
                : " " + result.skipped().size() + " images could not be rendered.",
            result.markCount() == 0
                ? ""
                : String.format(
                    Locale.ROOT,
                    "%nYour %d ring%s go in a second request, after a blind read.",
                    result.markCount(),
                    result.markCount() == 1 ? "" : "s"),
            result.directory());
    Object[] options = {"Send to OpenAI…", "Send to Claude…", "Open Folder", "Close"};
    int choice =
        JOptionPane.showOptionDialog(
            this,
            message,
            "AI Packet (Dry Run)",
            JOptionPane.DEFAULT_OPTION,
            JOptionPane.INFORMATION_MESSAGE,
            null,
            options,
            options[2]);
    switch (choice) {
      case 0 ->
          sendAiPacket(
              result.directory(), AiProvider.OPENAI, result.imageCount(), result.markCount());
      case 1 ->
          sendAiPacket(
              result.directory(), AiProvider.ANTHROPIC, result.imageCount(), result.markCount());
      case 2 -> openAiPacketFolder(result.directory());
      default -> {
        // Closed.
      }
    }
  }

  private record AiSendResult(
      AiPacketSender.Sent blind, AiPacketSender.Sent marked, String markedError) {}

  private void showKeyHelp(AiProvider provider) {
    JTextArea help =
        new JTextArea(
            "No "
                + provider.label()
                + " API key was found. To add one, paste this into Terminal and press Return:\n\n"
                + provider.keychainCommand()
                + "\n\nWhen it asks, paste your key (nothing appears) and press Return. Then"
                + " clear the clipboard with: pbcopy < /dev/null\nThen send again.");
    help.setEditable(false);
    help.setLineWrap(true);
    help.setWrapStyleWord(true);
    help.setColumns(60);
    ComposerDialogSupport.showMessage(
        this, help, "Send to " + provider.label(), JOptionPane.INFORMATION_MESSAGE);
  }

  private void sendAiPacket(Path packet, AiProvider provider, int imageCount, int markCount) {
    Optional<String> key = provider.apiKey();
    if (key.isEmpty()) {
      showKeyHelp(provider);
      return;
    }
    WProperties persistence = GuiUtils.getUICore().getLocalPersistence();
    String modelKey = "report.composer.ai.model." + provider.fileSuffix();
    JTextField model =
        new JTextField(persistence.getProperty(modelKey, provider.defaultModel()), 24);
    JPanel panel = new JPanel(new BorderLayout(0, 8));
    panel.add(
        new JLabel(
            "<html>Send up to "
                + imageCount
                + " de-identified images and their labels to "
                + provider.label()
                + "."
                + (markCount == 0
                    ? ""
                    : "<br>A blind read goes first, then a second request with your "
                        + markCount
                        + (markCount == 1 ? " ring." : " rings."))
                + "<br>Look through the images for burned-in names or dates first.</html>"),
        BorderLayout.NORTH);
    panel.add(
        GuiUtils.getFlowLayoutPanel(FlowLayout.LEADING, 4, 0, new JLabel("Model:"), model),
        BorderLayout.CENTER);
    int choice =
        JOptionPane.showConfirmDialog(
            this,
            panel,
            "Send to " + provider.label(),
            JOptionPane.OK_CANCEL_OPTION,
            JOptionPane.WARNING_MESSAGE);
    String chosenModel = model.getText().strip();
    if (choice != JOptionPane.OK_OPTION || chosenModel.isEmpty()) {
      return;
    }
    persistence.setProperty(modelKey, chosenModel);
    InteractionRecorder.record(
        "ai_packet_sent",
        Map.of(
            "provider", provider.name(),
            "model", chosenModel,
            "images", imageCount,
            "marks", markCount));
    aiPacketButton.setEnabled(false);
    statusLabel.setText("Waiting for " + provider.label() + "…");
    new SwingWorker<AiSendResult, Void>() {
      @Override
      protected AiSendResult doInBackground() throws IOException, InterruptedException {
        Clock clock = Clock.systemDefaultZone();
        AiPacketSender.Sent blind =
            AiPacketSender.send(
                packet, provider, chosenModel, key.get(), provider.endpoint(), clock);
        if (!AiPacketSender.hasMarks(packet)) {
          return new AiSendResult(blind, null, "");
        }
        try {
          AiPacketSender.Sent marked =
              AiPacketSender.sendMarked(
                  packet,
                  provider,
                  chosenModel,
                  key.get(),
                  provider.endpoint(),
                  clock,
                  blind.answer());
          return new AiSendResult(blind, marked, "");
        } catch (IOException e) {
          // The blind read is still worth showing when the ringed request fails.
          return new AiSendResult(blind, null, e.getMessage());
        }
      }

      @Override
      protected void done() {
        aiPacketButton.setEnabled(true);
        try {
          AiSendResult result = get();
          refreshAiReports();
          if (!result.markedError().isEmpty()) {
            showWarning(
                "The blind read worked, but the request with your rings failed: "
                    + result.markedError());
          }
          AiPacketSender.Sent shown = result.marked() == null ? result.blind() : result.marked();
          showAiAnswer(shown.answerText(), packet);
        } catch (InterruptedException error) {
          Thread.currentThread().interrupt();
        } catch (ExecutionException error) {
          statusLabel.setText(provider.label() + " request failed.");
          showWarning(
              provider.label()
                  + " request failed: "
                  + error.getCause().getMessage()
                  + "\nAny response was saved in the packet folder.");
        }
      }
    }.execute();
  }

  // One button per saved AI answer for the current study, newest first; older ones go in More….
  private void refreshAiReports() {
    aiReportsPanel.removeAll();
    List<AiReports.Report> reports =
        currentDraft == null ? List.of() : AiReports.forStudy(AI_PACKET_ROOT, activeStudyKey);
    aiReview.reports(reports);
    LocalDate today = LocalDate.now();
    if (!reports.isEmpty()) {
      aiReportsPanel.add(new JLabel("AI reports:"));
      reports.stream()
          .limit(AI_REPORT_BUTTONS)
          .forEach(r -> aiReportsPanel.add(aiReportButton(r, today)));
      if (reports.size() > AI_REPORT_BUTTONS) {
        JPopupMenu older = new JPopupMenu();
        for (AiReports.Report report : reports.subList(AI_REPORT_BUTTONS, reports.size())) {
          JMenuItem item = new JMenuItem(report.label(today));
          item.addActionListener(event -> showAiReport(report));
          older.add(item);
        }
        JButton more = new JButton("More…");
        more.addActionListener(event -> older.show(more, 0, more.getHeight()));
        aiReportsPanel.add(more);
      }
    }
    aiReportsPanel.setVisible(!reports.isEmpty());
    aiReportsPanel.revalidate();
    aiReportsPanel.repaint();
  }

  private JButton aiReportButton(AiReports.Report report, LocalDate today) {
    JButton button = new JButton(report.label(today));
    button.setToolTipText(
        (report.provider().isBlank() ? "" : report.provider() + ", ")
            + report.model()
            + " — "
            + report.file().getFileName());
    button.addActionListener(event -> showAiReport(report));
    return button;
  }

  private Selection reviewSelection(AstraReview read) {
    if (!views.isVisible(ComposerViewLayout.AI_REVIEW) || !canApply(read, currentDraft))
      return null;
    return activeSelection().orElse(null);
  }

  private boolean canApply(AstraReview read, ReportDraft draft) {
    return draft != null
        && draft == currentDraft
        && !exportInProgress
        && !recorderDisposed
        && aiReview.showing(read)
        && read.studyKey().equals(draft.context().draftKey())
        && matchesLoadedRead(read);
  }

  private boolean matchesLoadedRead(AstraReview read) {
    return !recorderDisposed
        && !inbox.needsCheck(read.studyKey())
        && activeSelection()
            .filter(s -> read.studyKey().equals(s.context().studyInstanceUid()))
            .flatMap(s -> AiPacketSources.research(s.canvas().getSeries(), read.exam()))
            .filter(
                s ->
                    astraQueue.matchesInventory(
                        read, AstraStudy.inventory(s), inbox.importedVersion(read.studyKey())))
            .isPresent()
        && read.stillCurrent(AI_PACKET_ROOT, activeStudyKey, selectedExamTemplate());
  }

  private void applyReview(AstraReview read) {
    ReportDraft draft = currentDraft;
    if (!canApply(read, draft)) {
      showWarning(
          "Check the study, template and loaded series. The saved read may be out of date. Nothing was added.");
      return;
    }
    savePendingStructuredFindings();
    AstraReview.Merge proposed = read.preview(draft.snapshot());
    if (proposed.addition().isEmpty() && proposed.images().isEmpty()) {
      showWarning("All accepted lines are already present. No instructions changed.");
      return;
    }
    if (!AstraReviewPanel.confirm(this, read, proposed)) return;
    // A modal dialog runs a nested event loop. Recheck the viewport, draft and saved files.
    if (!canApply(read, draft) || !proposed.equals(read.preview(draft.snapshot()))) {
      showWarning("The study, draft or read changed during review. Nothing was applied.");
      return;
    }
    if (!read.acceptedEvidencePresent()) {
      showWarning(
          "Saved evidence changed or is missing. Check the original study. Nothing was added.");
      return;
    }
    List<KeyImageCapture> images;
    try {
      images = astraNavigation.captures(read);
    } catch (IOException | RuntimeException unavailable) {
      showWarning("A kept frame could not be verified. Recheck or skip it. Nothing was added.");
      return;
    }
    proposed.appendTo(reportInstructions);
    images.forEach(draft::addKeyImage);
    aiReview.applied();
    if (!images.isEmpty()) {
      refreshAll();
      keyImageList.setSelectedValue(images.getFirst(), true);
      persistCurrentDraft();
    }
    views.show(ComposerViewLayout.COMPOSE);
    ComposerTextEditing.edit(reportInstructions);
    statusLabel.setText(
        images.isEmpty()
            ? "Reviewed wording added to instructions. Export is separate."
            : "Reviewed items added. See Key Images to edit captions or remove images.");
  }

  private void showAiReport(AiReports.Report report) {
    try {
      String full = Files.readString(report.file());
      if (AstraReview.supported(report)) aiReview.revealed(null);
      var review = LumbarReview.load(report, instructionHistory);
      if (review.isEmpty()) {
        showAiAnswer(full, report.packet());
        return;
      }
      String studyKey = activeStudyKey;
      ReportDraft original = currentDraft;
      var edited = review.get().show(this, full, this::openAiPacketFolder);
      if (edited.isEmpty()) return;
      if (studyKey == null
          || !studyKey.equals(activeStudyKey)
          || original == null
          || original != currentDraft
          || !studyKey.equals(original.context().draftKey())
          || selectedExamTemplate() != ExamTemplate.LUMBAR_SPINE
          || !AiReports.forStudy(AI_PACKET_ROOT, studyKey).contains(report)
          || activeSelection().filter(s -> studyKey.equals(s.context().draftKey())).isEmpty()) {
        showWarning("Open the original lumbar study to append shorthand. No instructions changed.");
        return;
      }
      String existing = reportInstructions.getText();
      String addition = edited.get();
      if (existing.stripTrailing().equals(addition)
          || existing.stripTrailing().endsWith("\n" + addition)) {
        statusLabel.setText("These instructions are already present.");
        return;
      }
      reportInstructions.append(
          (existing.isEmpty() || existing.endsWith("\n") ? "" : "\n") + addition);
      statusLabel.setText("Reviewed shorthand appended to instructions.");
    } catch (IOException e) {
      showWarning("That AI report is no longer available.");
      refreshAiReports();
    }
  }

  private void updateMarkingControls() {
    int rings = activeStudyKey == null ? 0 : aiMarks.forStudy(activeStudyKey).size();
    boolean active = markingMode != null && markingMode.isActive();
    markingButton.setSelected(active);
    markingButton.setText(
        (active ? "Marking" : "Mark Findings") + (rings == 0 ? "" : " (" + rings + ")"));
    var entry =
        ShortcutManager.getInstance().getEntry(ShortcutManager.ID_REPORT_COMPOSER_MARKING_MODE);
    String binding = entry == null ? "" : entry.getShortcutText().replace("Meta", "Cmd");
    markingButton.setToolTipText(
        "Ring findings for the AI: click a finding in the viewer, click inside a ring to remove it"
            + (binding.isEmpty() ? "" : " — " + binding));
    clearRingsButton.setEnabled(rings > 0);
    if (active) {
      statusLabel.setText(
          "Marking: click findings in the viewer; click inside a ring to remove it. Esc"
              + (binding.isEmpty() ? "" : " or " + binding)
              + " to finish.");
    }
  }

  private void clearRings() {
    if (activeStudyKey == null) return;
    aiMarks.clear(activeStudyKey);
    DicomContextReader.visibleCanvases().forEach(viewport -> viewport.canvas().repaint());
    updateMarkingControls();
  }

  private void showAiAnswer(String answer, Path packet) {
    statusLabel.setText("AI answer saved in the packet folder.");
    JTextArea text = ComposerTextEditing.install(new JTextArea(answer, 30, 90));
    text.setEditable(false);
    text.setLineWrap(true);
    text.setWrapStyleWord(true);
    text.setCaretPosition(0);
    Object[] options = {"Open Folder", "Close"};
    int choice =
        JOptionPane.showOptionDialog(
            this,
            new JScrollPane(text),
            "AI Answer",
            JOptionPane.DEFAULT_OPTION,
            JOptionPane.PLAIN_MESSAGE,
            null,
            options,
            options[1]);
    if (choice == 0) {
      openAiPacketFolder(packet);
    }
  }

  private void openAiPacketFolder(Path packet) {
    if (!Desktop.isDesktopSupported()) {
      return;
    }
    try {
      Desktop.getDesktop().open(packet.toFile());
    } catch (IOException error) {
      showWarning("The AI packet folder could not be opened.");
    }
  }

  private void openLastExport() {
    if (lastExportDirectory == null || !Desktop.isDesktopSupported()) {
      return;
    }
    try {
      Desktop.getDesktop().open(lastExportDirectory.toFile());
    } catch (IOException error) {
      showWarning("The exported folder could not be opened.");
    }
  }

  private void refreshAll() {
    String selectedFindingId =
        findingList.getSelectedValue() == null ? null : findingList.getSelectedValue().id();
    String selectedKeyImageId =
        keyImageList.getSelectedValue() == null ? null : keyImageList.getSelectedValue().id();
    findingModel.clear();
    keyImageModel.clear();
    if (currentDraft != null) {
      currentDraft.findings().forEach(findingModel::addElement);
      currentDraft.keyImages().forEach(keyImageModel::addElement);
    }
    refreshReportInstructions();
    selectFinding(selectedFindingId);
    selectKeyImage(selectedKeyImageId);
    refreshPreview();
    exportButton.setEnabled(currentDraft != null && !exportInProgress);
    exportButton.setText(
        currentDraft != null
                && currentDraft.snapshot().isEmpty()
                && selectedExamTemplate() == ExamTemplate.LUMBAR_SPINE
            ? "Finish Normal Case"
            : "Export Instruction Packet");
    scheduleDraftSave();
  }

  private void refreshReportInstructions() {
    String value = currentDraft == null ? "" : currentDraft.reportInstructions();
    reportInstructions.setEnabled(currentDraft != null);
    reportQuickPhrases.setAvailable(currentDraft != null);
    if (reportInstructions.getText().equals(value)) {
      return;
    }
    updatingReportInstructions = true;
    try {
      reportInstructions.setText(value);
      reportInstructions.setCaretPosition(0);
    } finally {
      updatingReportInstructions = false;
    }
  }

  private void refreshPreview() {
    previewRefreshTimer.stop();
    String formatted =
        currentDraft == null
            ? "Select a DICOM study to begin."
            : ReportTextFormatter.format(currentDraft.snapshot());
    if (!formatted.equals(previewArea.getText())) {
      previewArea.setText(formatted);
      previewArea.setCaretPosition(0);
    }
  }

  private boolean requireActiveDraft() {
    if (currentDraft == null) {
      showWarning("Select a DICOM image before composing a report.");
      return false;
    }
    return true;
  }

  private FindingEntry selectedFindingById(String id) {
    if (currentDraft == null) {
      return null;
    }
    return currentDraft.findings().stream()
        .filter(finding -> finding.id().equals(id))
        .findFirst()
        .orElse(null);
  }

  private void selectFinding(String id) {
    if (id == null) {
      return;
    }
    for (int index = 0; index < findingModel.size(); index++) {
      if (findingModel.get(index).id().equals(id)) {
        findingList.setSelectedIndex(index);
        return;
      }
    }
  }

  private void selectKeyImage(String id) {
    if (id == null) {
      return;
    }
    for (int index = 0; index < keyImageModel.size(); index++) {
      if (keyImageModel.get(index).id().equals(id)) {
        keyImageList.setSelectedIndex(index);
        return;
      }
    }
  }

  private void initializeOutputDirectory() {
    String saved = GuiUtils.getUICore().getLocalPersistence().getProperty(OUTPUT_DIRECTORY_KEY, "");
    if (!saved.isBlank()) {
      try {
        lastChosenOutputDirectory = Path.of(saved).toAbsolutePath().normalize();
      } catch (java.nio.file.InvalidPathException ignored) {
        // A stale chooser preference must not block startup or the study-derived default.
      }
    }
  }

  private void updateOutputDirectory(String studyKey, Optional<Path> importDirectory) {
    Path resolved =
        transcriptionDestination
            .resolve(studyKey, importDirectory)
            .map(Destination::directory)
            .orElse(null);
    if (!java.util.Objects.equals(outputDirectory, resolved)) {
      outputDirectory = resolved;
      updateOutputFolderLabel();
    }
  }

  private void updateOutputFolderLabel() {
    if (outputDirectory == null) {
      outputFolderLabel.setText("No transcription folder selected");
      outputFolderLabel.setToolTipText(null);
    } else {
      String name =
          Optional.ofNullable(outputDirectory.getFileName()).orElse(outputDirectory).toString();
      outputFolderLabel.setText(
          "Destination: "
              + name
              + ("notes".equals(name) && outputDirectory.getParent() != null
                  ? " — "
                      + Optional.ofNullable(outputDirectory.getParent().getFileName())
                          .orElse(outputDirectory.getParent())
                  : ""));
      outputFolderLabel.setToolTipText(outputDirectory.toString());
    }
  }

  private static String reportBody(ReportPacket packet) {
    String reportText = packet.reportText();
    return "REPORT TEXT / INSTRUCTIONS\n"
        + (reportText.isBlank() ? "[No report text entered]" : reportText);
  }

  private void showExportToast(String message) {
    List<DefaultView2d<?>> canvases = new ArrayList<>();
    for (var viewport : DicomContextReader.visibleCanvases()) {
      canvases.add(viewport.canvas());
    }
    if (canvases.isEmpty()) return;
    org.weasis.core.ui.editor.image.ViewCanvasOverlay toast =
        (g, canvas) -> {
          g.setRenderingHint(
              java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON);
          g.setRenderingHint(
              java.awt.RenderingHints.KEY_TEXT_ANTIALIASING,
              java.awt.RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
          g.setFont(canvas.getFont().deriveFont(Font.BOLD, 12f));
          java.awt.FontMetrics metrics = g.getFontMetrics();
          int padX = 12;
          int padY = 4;
          int width = metrics.stringWidth(message) + padX * 2;
          int height = metrics.getHeight() + padY * 2;
          int x = (canvas.getWidth() - width) / 2;
          int y = 26;
          g.setColor(new Color(22, 128, 61, 215));
          g.fillRoundRect(x, y, width, height, height, height);
          g.setColor(new Color(255, 255, 255, 245));
          g.drawString(message, x + padX, y + padY + metrics.getAscent());
        };
    canvases.forEach(canvas -> ComposerOverlays.set(canvas, EXPORT_TOAST_OVERLAY, toast));
    if (exportToastTimer != null) exportToastTimer.stop();
    exportToastTimer =
        new Timer(
            1800,
            event ->
                canvases.forEach(canvas -> ComposerOverlays.remove(canvas, EXPORT_TOAST_OVERLAY)));
    exportToastTimer.setRepeats(false);
    exportToastTimer.start();
  }

  private void showWarning(String message) {
    ComposerDialogSupport.showMessage(this, message, BUTTON_NAME, JOptionPane.WARNING_MESSAGE);
  }

  /** Defers a warning so its modal dialog cannot re-enter a study switch that is in progress. */
  private void warnLater(String message) {
    SwingUtilities.invokeLater(() -> showWarning(message));
  }

  private void reportCaptureFailure(RuntimeException error) {
    LOGGER.warn("Key image capture failed: {}", diagnostic(error));
    showWarning(
        "The key image could not be captured:\n"
            + userMessage(error)
            + "\nNothing was added to the draft.");
  }

  private static String studyLabel(CaseContext context) {
    String date = context.studyDate();
    String shownDate =
        date.matches("\\d{8}")
            ? date.substring(4, 6) + "/" + date.substring(6) + "/" + date.substring(0, 4)
            : date;
    return shownDate.isBlank() ? context.examTitle() : context.examTitle() + ", " + shownDate;
  }

  /** The innermost cause's message, for the reader; it may name files or patients. */
  static String userMessage(Throwable error) {
    Throwable cause = error;
    for (int depth = 0; cause.getCause() != null && depth < 10; depth++) {
      cause = cause.getCause();
    }
    String message = cause.getMessage();
    return message == null || message.isBlank() ? cause.getClass().getSimpleName() : message;
  }

  /**
   * Exception types and where they were thrown, for the log. Messages are left out because they can
   * carry paths or names that identify a patient.
   */
  static String diagnostic(Throwable error) {
    StringBuilder text = new StringBuilder();
    Throwable cause = error;
    for (int depth = 0; cause != null && depth < 10; depth++, cause = cause.getCause()) {
      if (!text.isEmpty()) {
        text.append(" caused by ");
      }
      text.append(cause.getClass().getName());
      StackTraceElement[] trace = cause.getStackTrace();
      if (trace.length > 0) {
        text.append(" at ").append(trace[0]);
      }
    }
    return text.toString();
  }

  private static JPanel verticalPanel() {
    return new WidthTrackingPanel();
  }

  private static <T extends JPanel> T fillWidth(T panel) {
    panel.setAlignmentX(Component.LEFT_ALIGNMENT);
    Dimension maximum = panel.getMaximumSize();
    panel.setMaximumSize(new Dimension(Integer.MAX_VALUE, maximum.height));
    return panel;
  }

  private static JTextArea textArea(int rows) {
    JTextArea area = new JTextArea(rows, FIELD_COLUMNS);
    area.setLineWrap(true);
    area.setWrapStyleWord(true);
    return ComposerTextEditing.install(area);
  }

  private static JButton iconButton(ActionIcon icon, String tooltip) {
    JButton button = new JButton(ResourceUtil.getIcon(icon));
    button.setToolTipText(tooltip);
    button.setPreferredSize(new Dimension(30, 28));
    return button;
  }

  private static final class WidthTrackingPanel extends JPanel implements Scrollable {
    WidthTrackingPanel() {
      setLayout(new javax.swing.BoxLayout(this, javax.swing.BoxLayout.Y_AXIS));
    }

    @Override
    public Dimension getPreferredScrollableViewportSize() {
      return getPreferredSize();
    }

    @Override
    public int getScrollableUnitIncrement(Rectangle visibleRect, int orientation, int direction) {
      return 16;
    }

    @Override
    public int getScrollableBlockIncrement(Rectangle visibleRect, int orientation, int direction) {
      int extent = orientation == SwingConstants.VERTICAL ? visibleRect.height : visibleRect.width;
      return Math.max(16, extent - 16);
    }

    @Override
    public boolean getScrollableTracksViewportWidth() {
      return true;
    }

    @Override
    public boolean getScrollableTracksViewportHeight() {
      return false;
    }
  }

  private static final class TooltipListRenderer extends DefaultListCellRenderer {
    @Override
    public Component getListCellRendererComponent(
        JList<?> list, Object value, int index, boolean isSelected, boolean cellHasFocus) {
      JLabel component =
          (JLabel) super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
      component.setToolTipText(value == null ? null : value.toString());
      return component;
    }
  }

  record CaptureViewport(int viewportNumber, DefaultView2d<DicomImageElement> canvas) {
    @Override
    public String toString() {
      String prefix = "Viewport " + viewportNumber;
      return DicomContextReader.currentReference(canvas)
          .map(reference -> prefix + " - " + reference.humanReference())
          .orElse(prefix + " - No image");
    }
  }
}
