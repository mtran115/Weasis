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

import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.GridLayout;
import java.awt.Insets;
import java.awt.event.ActionListener;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.JToggleButton;
import javax.swing.text.JTextComponent;
import org.weasis.core.api.gui.util.GuiUtils;
import org.weasis.core.api.util.ResourceUtil;
import org.weasis.core.api.util.ResourceUtil.ActionIcon;
import org.weasis.dicom.reportcomposer.HandFindingBuilder.BonePart;
import org.weasis.dicom.reportcomposer.HandFindingBuilder.BoneSelection;
import org.weasis.dicom.reportcomposer.HandFindingBuilder.CarpalBone;
import org.weasis.dicom.reportcomposer.HandFindingBuilder.CystSelection;
import org.weasis.dicom.reportcomposer.HandFindingBuilder.Degree;
import org.weasis.dicom.reportcomposer.HandFindingBuilder.Digit;
import org.weasis.dicom.reportcomposer.HandFindingBuilder.EffusionSize;
import org.weasis.dicom.reportcomposer.HandFindingBuilder.FirstCmcOaSelection;
import org.weasis.dicom.reportcomposer.HandFindingBuilder.HandSide;
import org.weasis.dicom.reportcomposer.HandFindingBuilder.JointLevel;
import org.weasis.dicom.reportcomposer.HandFindingBuilder.JointSelection;
import org.weasis.dicom.reportcomposer.HandFindingBuilder.LimitedExam;
import org.weasis.dicom.reportcomposer.HandFindingBuilder.PhalanxSegment;
import org.weasis.dicom.reportcomposer.HandFindingBuilder.PhalanxSelection;
import org.weasis.dicom.reportcomposer.HandFindingBuilder.Selection;
import org.weasis.dicom.reportcomposer.HandFindingBuilder.TendonSelection;

final class HandFormPanel extends JPanel implements ChordForm {
  static final String CHORD_REFERENCE =
      """
      ~           chord mode on / off

      Global structure; stays until the next one
        1 1st CMC OA
        2 Ganglion or synovial cyst
        3 Soft tissue swelling
        4 Limited exam
        0 Free text box

      On 1st CMC OA (1)
      d1-d3       mild, moderate, severe (d0 clear)
      e c s       marrow edema, cystic change,
                    radial subluxation
      x           extras text

      On cyst (2) / swelling (3)
      d v r u     dorsal, volar, radial, ulnar
      x           size/level (cyst) or location (swelling)

      On limited exam (4)
      m a         motion, artifact

      Digit groups (1 thumb to 5 pinky)
      m1-m5       metacarpal
        d1-d4     contusion (1 mild 2 mod 3 sev 4 min 0 clr)
        f o c     contusion/fx, edema/OA, cystic
        h b       head, base (b + digit switches to carpal)
        x         extras text

      p1-p5       phalanx
        p i t     proximal, middle, distal
        d1-d4 f o c h b x   same as metacarpal

      f1-f5       flexor tendon tenosynovitis
        d1-d4     1 mild 2 mod 3 sev 4 min 0 clr
        e         extensor tendon instead
        x         extras text

      j1-j5       joint effusion
        m p t c   MCP, PIP (IP on 1st), DIP, CMC
        d1 d2     small, moderate (d0 clear)
        x         extras text

      Carpals / distal forearm (exact Wrist codes)
        b1 Distal radius   b2 Distal ulna
        b3 Scaphoid        b4 Lunate
        b5 Triquetrum      b6 Trapezium
        b7 Trapezoid       b8 Capitate
        b9 Hamate          b0 Pisiform
        d1-d4 f o c x      same as metacarpal

      Backspace   remove last key or token
      Esc         drop pending / exit text
      ⌘Enter      submit form · / toggle sheet
      """;

  private static final List<Degree> DEGREES =
      List.of(Degree.MINIMAL, Degree.MILD, Degree.MODERATE, Degree.SEVERE);
  private static final List<Degree> OA_DEGREES =
      List.of(Degree.MILD, Degree.MODERATE, Degree.SEVERE);
  private static final List<BonePart> BONE_PARTS = List.of(BonePart.HEAD, BonePart.BASE);
  private static final List<PhalanxSegment> PHALANX_SEGMENTS =
      List.of(PhalanxSegment.PROXIMAL, PhalanxSegment.MIDDLE, PhalanxSegment.DISTAL);
  private static final List<JointLevel> JOINT_LEVELS =
      List.of(JointLevel.MCP, JointLevel.PIP, JointLevel.DIP, JointLevel.CMC);
  private static final List<EffusionSize> EFFUSION_SIZES =
      List.of(EffusionSize.SMALL, EffusionSize.MODERATE);

  private final JToggleButton normal = new FindingToggleButton("Normal hand MRI");
  private final DirectChoiceControl<LimitedExam> limitedExam =
      new DirectChoiceControl<>(List.of(LimitedExam.MOTION, LimitedExam.ARTIFACT), 2);
  private final FirstCmcControls firstCmcOa = new FirstCmcControls();
  private final Map<Digit, BoneControls> metacarpals = new EnumMap<>(Digit.class);
  private final Map<Digit, PhalanxControls> phalanges = new EnumMap<>(Digit.class);
  private final Map<CarpalBone, BoneControls> carpals = new EnumMap<>(CarpalBone.class);
  private final Map<Digit, TendonControls> tendons = new EnumMap<>(Digit.class);
  private final Map<Digit, JointControls> joints = new EnumMap<>(Digit.class);
  private final Map<HandSide, JToggleButton> cystSides = new EnumMap<>(HandSide.class);
  private final JTextField cystSize = ComposerTextEditing.install(new JTextField(5));
  private final JTextField cystLevel = ComposerTextEditing.install(new JTextField(12));
  private final Map<HandSide, JToggleButton> swelling = new EnumMap<>(HandSide.class);
  private final JTextField swellingExtras = ComposerTextEditing.install(new JTextField(12));
  private final JTextArea freeText = ComposerTextEditing.install(new JTextArea(3, 24));
  private final JButton resetButton = new JButton(ResourceUtil.getIcon(ActionIcon.RESET));
  private final JButton otherFindingButton = new JButton("Other Finding");
  private final JButton addButton = new JButton("Add Selected Findings");

  HandFormPanel() {
    setLayout(new BoxLayout(this, BoxLayout.Y_AXIS));
    setBorder(BorderFactory.createTitledBorder("Structured hand findings"));
    JPanel top = FormRows.rowsPanel("Overall");
    normal.setMargin(new Insets(2, 7, 2, 7));
    JPanel normalRow = new JPanel(new FlowLayout(FlowLayout.LEADING, 0, 0));
    normalRow.add(normal);
    FormRows.addRow(top, 0, "Normal", normalRow);
    FormRows.addRow(top, 1, "Limited exam", limitedExam.panel());
    FormRows.addRow(top, 2, "1st CMC OA", firstCmcOa.panel);

    for (JPanel section :
        List.of(
            top,
            buildMetacarpalsPanel(),
            buildPhalangesPanel(),
            buildCarpalsPanel(),
            buildTendonsPanel(),
            buildJointsPanel(),
            buildSoftTissuePanel(),
            buildFreeTextPanel())) {
      add(FormRows.stretch(section));
    }
    otherFindingButton.setIcon(ResourceUtil.getIcon(ActionIcon.DRAW_TEXT));
    addButton.setIcon(ResourceUtil.getIcon(ActionIcon.PLUS));
    add(
        FormRows.stretch(
            GuiUtils.getFlowLayoutPanel(
                FlowLayout.TRAILING, 5, 5, resetButton, otherFindingButton, addButton)));
    setAlignmentX(LEFT_ALIGNMENT);
    setMaximumSize(new Dimension(Integer.MAX_VALUE, getPreferredSize().height));

    ActionListener clearNormal = event -> normal.setSelected(false);
    positiveChoices().forEach(control -> control.addActionListener(clearNormal));
    positiveToggles().forEach(button -> button.addActionListener(clearNormal));
    cystSides.values().forEach(button -> button.addActionListener(event -> refreshCyst()));
    swelling.values().forEach(button -> button.addActionListener(event -> refreshSwelling()));
    normal.addActionListener(
        event -> {
          if (normal.isSelected()) {
            clearPositiveSelections();
          }
        });
    resetButton.setToolTipText("Clear hand form");
    resetButton.setPreferredSize(new Dimension(30, 28));
    resetButton.addActionListener(event -> clearSelections());
    refreshCyst();
    refreshSwelling();
  }

  void addSubmitListener(ActionListener listener) {
    addButton.addActionListener(listener);
  }

  void addOtherFindingListener(ActionListener listener) {
    otherFindingButton.addActionListener(listener);
  }

  @Override
  public List<Target> chordTargets() {
    return List.of(
        firstCmcOa.chordTarget(),
        new Target(
            "Ganglion or synovial cyst",
            List.of(),
            keys(
                'v', cystSides.get(HandSide.VOLAR),
                'd', cystSides.get(HandSide.DORSAL),
                'r', cystSides.get(HandSide.RADIAL),
                'u', cystSides.get(HandSide.ULNAR)),
            cystSize),
        new Target(
            "Soft tissue swelling",
            List.of(),
            keys(
                'd', swelling.get(HandSide.DORSAL),
                'v', swelling.get(HandSide.VOLAR),
                'r', swelling.get(HandSide.RADIAL),
                'u', swelling.get(HandSide.ULNAR)),
            swellingExtras),
        new Target(
            "Limited exam",
            List.of(),
            keys(
                'm', limitedExam.button(LimitedExam.MOTION),
                'a', limitedExam.button(LimitedExam.ARTIFACT)),
            null));
  }

  @Override
  public Map<Character, List<Target>> prefixedTargets() {
    List<Target> mcTargets = new ArrayList<>();
    metacarpals.forEach(
        (digit, controls) ->
            mcTargets.add(controls.chordTarget(digit.ordinalWord() + " metacarpal")));
    List<Target> phalanxTargets = new ArrayList<>();
    phalanges.forEach(
        (digit, controls) ->
            phalanxTargets.add(controls.chordTarget(digit.ordinalWord() + " phalanx")));
    List<Target> tendonTargets = new ArrayList<>();
    tendons.forEach(
        (digit, controls) ->
            tendonTargets.add(controls.chordTarget(digit.ordinalWord() + " tendon")));
    List<Target> jointTargets = new ArrayList<>();
    joints.forEach(
        (digit, controls) ->
            jointTargets.add(controls.chordTarget(digit.ordinalWord() + " joint")));
    List<Target> carpalTargets = new ArrayList<>();
    carpals.forEach(
        (bone, controls) -> carpalTargets.add(controls.chordTarget(bone.toString())));

    Map<Character, List<Target>> groups = new LinkedHashMap<>();
    groups.put('m', mcTargets);
    groups.put('p', phalanxTargets);
    groups.put('f', tendonTargets);
    groups.put('j', jointTargets);
    groups.put('b', carpalTargets);
    return groups;
  }

  @Override
  public JTextComponent freeText() {
    return freeText;
  }

  Selection selection() {
    Map<Digit, BoneSelection> selectedMc = new EnumMap<>(Digit.class);
    metacarpals.forEach((digit, controls) -> selectedMc.put(digit, controls.selection()));
    Map<Digit, PhalanxSelection> selectedPhalanges = new EnumMap<>(Digit.class);
    phalanges.forEach((digit, controls) -> selectedPhalanges.put(digit, controls.selection()));
    Map<CarpalBone, BoneSelection> selectedCarpals = new EnumMap<>(CarpalBone.class);
    carpals.forEach((bone, controls) -> selectedCarpals.put(bone, controls.selection()));
    Map<Digit, TendonSelection> selectedTendons = new EnumMap<>(Digit.class);
    tendons.forEach((digit, controls) -> selectedTendons.put(digit, controls.selection()));
    Map<Digit, JointSelection> selectedJoints = new EnumMap<>(Digit.class);
    joints.forEach((digit, controls) -> selectedJoints.put(digit, controls.selection()));
    List<HandSide> selectedCystSides =
        cystSides.entrySet().stream()
            .filter(entry -> entry.getValue().isSelected())
            .map(Map.Entry::getKey)
            .toList();
    List<HandSide> selectedSwelling =
        swelling.entrySet().stream()
            .filter(entry -> entry.getValue().isSelected())
            .map(Map.Entry::getKey)
            .toList();
    return new Selection(
        normal.isSelected(),
        limitedExam.selectionOr(LimitedExam.NONE),
        firstCmcOa.selection(),
        selectedMc,
        selectedPhalanges,
        selectedCarpals,
        selectedTendons,
        selectedJoints,
        new CystSelection(selectedCystSides, cystSize.getText(), cystLevel.getText()),
        selectedSwelling,
        swellingExtras.getText(),
        freeText.getText());
  }

  void clearSelections() {
    normal.setSelected(false);
    clearPositiveSelections();
    freeText.setText("");
  }

  private void clearPositiveSelections() {
    positiveChoices().forEach(DirectChoiceControl::clear);
    positiveToggles().forEach(button -> button.setSelected(false));
    firstCmcOa.clearText();
    metacarpals.values().forEach(BoneControls::clearText);
    phalanges.values().forEach(PhalanxControls::clearText);
    carpals.values().forEach(BoneControls::clearText);
    tendons.values().forEach(TendonControls::clearText);
    joints.values().forEach(JointControls::clearText);
    cystSize.setText("");
    cystLevel.setText("");
    swellingExtras.setText("");
    refreshCyst();
    refreshSwelling();
  }

  @Override
  public void setEnabled(boolean enabled) {
    super.setEnabled(enabled);
    normal.setEnabled(enabled);
    positiveChoices().forEach(control -> control.setEnabled(enabled));
    positiveToggles().forEach(button -> button.setEnabled(enabled));
    firstCmcOa.setEnabled(enabled);
    metacarpals.values().forEach(controls -> controls.setEnabled(enabled));
    phalanges.values().forEach(controls -> controls.setEnabled(enabled));
    carpals.values().forEach(controls -> controls.setEnabled(enabled));
    tendons.values().forEach(controls -> controls.setEnabled(enabled));
    joints.values().forEach(controls -> controls.setEnabled(enabled));
    freeText.setEnabled(enabled);
    resetButton.setEnabled(enabled);
    otherFindingButton.setEnabled(enabled);
    addButton.setEnabled(enabled);
    if (enabled) {
      refreshCyst();
      refreshSwelling();
    } else {
      cystSize.setEnabled(false);
      cystLevel.setEnabled(false);
      swellingExtras.setEnabled(false);
    }
  }

  private List<DirectChoiceControl<?>> positiveChoices() {
    List<DirectChoiceControl<?>> controls = new ArrayList<>();
    controls.add(limitedExam);
    controls.add(firstCmcOa.degree);
    metacarpals.values().forEach(mc -> controls.addAll(mc.choices()));
    phalanges.values().forEach(p -> controls.addAll(p.choices()));
    carpals.values().forEach(c -> controls.addAll(c.choices()));
    tendons.values().forEach(t -> controls.add(t.tenosynovitis));
    joints.values().forEach(j -> controls.addAll(j.choices()));
    return controls;
  }

  private List<JToggleButton> positiveToggles() {
    List<JToggleButton> buttons = new ArrayList<>(firstCmcOa.toggles());
    metacarpals.values().forEach(mc -> buttons.addAll(mc.toggles()));
    phalanges.values().forEach(p -> buttons.addAll(p.toggles()));
    carpals.values().forEach(c -> buttons.addAll(c.toggles()));
    tendons.values().forEach(t -> buttons.add(t.extensor));
    buttons.addAll(cystSides.values());
    buttons.addAll(swelling.values());
    return buttons;
  }

  private JPanel buildMetacarpalsPanel() {
    JPanel panel = FormRows.rowsPanel("Metacarpals (m1–m5)");
    int row = 0;
    for (Digit digit : Digit.values()) {
      BoneControls controls = new BoneControls(true);
      metacarpals.put(digit, controls);
      FormRows.addInlineRow(panel, row++, digit.ordinalWord() + " MC", controls.contusion.panel());
      FormRows.addInlineRow(panel, row++, "", controls.detailRow);
    }
    return panel;
  }

  private JPanel buildPhalangesPanel() {
    JPanel panel = FormRows.rowsPanel("Phalanges (p1–p5)");
    int row = 0;
    for (Digit digit : Digit.values()) {
      PhalanxControls controls = new PhalanxControls();
      phalanges.put(digit, controls);
      FormRows.addInlineRow(
          panel, row++, digit.ordinalWord() + " digit", controls.segmentAndDegreeRow);
      FormRows.addInlineRow(panel, row++, "", controls.bone.detailRow);
    }
    return panel;
  }

  private JPanel buildCarpalsPanel() {
    JPanel panel = FormRows.rowsPanel("Carpals & distal forearm (b1–b0)");
    int row = 0;
    for (CarpalBone bone : CarpalBone.values()) {
      BoneControls controls = new BoneControls(false);
      carpals.put(bone, controls);
      FormRows.addInlineRow(panel, row++, bone.toString(), controls.contusion.panel());
      FormRows.addInlineRow(panel, row++, "", controls.detailRow);
    }
    return panel;
  }

  private JPanel buildTendonsPanel() {
    JPanel panel = FormRows.rowsPanel("Digit tenosynovitis (f1–f5)");
    int row = 0;
    for (Digit digit : Digit.values()) {
      TendonControls controls = new TendonControls();
      tendons.put(digit, controls);
      FormRows.addInlineRow(panel, row++, digit.toString(), controls.panel);
    }
    return panel;
  }

  private JPanel buildJointsPanel() {
    JPanel panel = FormRows.rowsPanel("Joint effusions (j1–j5)");
    int row = 0;
    for (Digit digit : Digit.values()) {
      JointControls controls = new JointControls();
      joints.put(digit, controls);
      FormRows.addInlineRow(panel, row++, digit.toString(), controls.panel);
    }
    return panel;
  }

  private JPanel buildSoftTissuePanel() {
    JPanel panel = FormRows.rowsPanel("Cyst & soft tissues");
    FormRows.addRow(
        panel,
        0,
        "Ganglion / synovial cyst",
        FormRows.toggleRow(List.of(HandSide.values()), cystSides, HandSide::toString));
    JPanel cystDetails = new JPanel(new FlowLayout(FlowLayout.LEADING, 4, 0));
    cystDetails.add(new JLabel("Size"));
    cystDetails.add(cystSize);
    cystDetails.add(new JLabel("Level"));
    cystDetails.add(cystLevel);
    FormRows.addRow(panel, 1, "Cyst size & joint level", cystDetails);
    FormRows.addRow(
        panel,
        2,
        "Soft tissue swelling",
        FormRows.toggleRow(List.of(HandSide.values()), swelling, HandSide::toString));
    FormRows.addRow(panel, 3, "Swelling location/extras", swellingExtras);
    return panel;
  }

  private JPanel buildFreeTextPanel() {
    JPanel panel = new JPanel(new BorderLayout(4, 4));
    panel.setBorder(BorderFactory.createTitledBorder("Free text"));
    freeText.setLineWrap(true);
    freeText.setWrapStyleWord(true);
    panel.add(new JScrollPane(freeText), BorderLayout.CENTER);
    return panel;
  }

  private void refreshCyst() {
    boolean hasCyst = cystSides.values().stream().anyMatch(JToggleButton::isSelected);
    cystSize.setEnabled(isEnabled() && hasCyst);
    cystLevel.setEnabled(isEnabled() && hasCyst);
  }

  private void refreshSwelling() {
    boolean hasSwelling = swelling.values().stream().anyMatch(JToggleButton::isSelected);
    swellingExtras.setEnabled(isEnabled() && hasSwelling);
  }

  private static Map<Character, JToggleButton> keys(Object... keysAndButtons) {
    Map<Character, JToggleButton> map = new LinkedHashMap<>();
    for (int i = 0; i < keysAndButtons.length; i += 2) {
      map.put((Character) keysAndButtons[i], (JToggleButton) keysAndButtons[i + 1]);
    }
    return map;
  }

  /** The buttons for d1 to d4: mild, moderate, severe, minimal. */
  private static List<JToggleButton> degreeButtons(DirectChoiceControl<Degree> control) {
    return List.of(
        control.button(Degree.MILD),
        control.button(Degree.MODERATE),
        control.button(Degree.SEVERE),
        control.button(Degree.MINIMAL));
  }

  private static final class FirstCmcControls {
    private final DirectChoiceControl<Degree> degree = new DirectChoiceControl<>(OA_DEGREES, 3);
    private final JToggleButton edema = new FindingToggleButton("Edema");
    private final JToggleButton cysticChange = new FindingToggleButton("Cystic");
    private final JToggleButton subluxation = new FindingToggleButton("Sublux");
    private final JTextField extras = ComposerTextEditing.install(new JTextField(8));
    private final JPanel panel = new JPanel(new BorderLayout(4, 4));

    FirstCmcControls() {
      JPanel toggles = new JPanel(new GridLayout(1, 0, 4, 2));
      for (JToggleButton button : toggles()) {
        button.setMargin(new Insets(2, 5, 2, 5));
        button.addActionListener(event -> refresh());
        toggles.add(button);
      }
      degree.addActionListener(event -> refresh());
      JPanel bottom = new JPanel(new BorderLayout(4, 0));
      bottom.add(toggles, BorderLayout.WEST);
      bottom.add(extras, BorderLayout.CENTER);
      panel.add(degree.panel(), BorderLayout.NORTH);
      panel.add(bottom, BorderLayout.CENTER);
      refresh();
    }

    List<JToggleButton> toggles() {
      return List.of(edema, cysticChange, subluxation);
    }

    FirstCmcOaSelection selection() {
      return new FirstCmcOaSelection(
          degree.selectionOr(Degree.NONE),
          edema.isSelected(),
          cysticChange.isSelected(),
          subluxation.isSelected(),
          extras.getText());
    }

    Target chordTarget() {
      return new Target(
          "1st CMC OA",
          List.of(
              degree.button(Degree.MILD),
              degree.button(Degree.MODERATE),
              degree.button(Degree.SEVERE)),
          keys('e', edema, 'c', cysticChange, 's', subluxation),
          extras);
    }

    void clearText() {
      extras.setText("");
      refresh();
    }

    void setEnabled(boolean enabled) {
      extras.setEnabled(enabled && selection().hasFinding());
    }

    void refresh() {
      extras.setEnabled(selection().hasFinding());
    }
  }

  private static final class BoneControls {
    private final DirectChoiceControl<Degree> contusion = new DirectChoiceControl<>(DEGREES, 4);
    private final DirectChoiceControl<BonePart> part;
    private final JToggleButton fracture = new FindingToggleButton("Contus/Fx");
    private final JToggleButton edema = new FindingToggleButton("Edema/OA");
    private final JToggleButton cysticChange = new FindingToggleButton("Cystic");
    private final JTextField extras = ComposerTextEditing.install(new JTextField(6));
    private final JPanel detailRow = new JPanel(new BorderLayout(4, 0));

    BoneControls(boolean hasPart) {
      part = hasPart ? new DirectChoiceControl<>(BONE_PARTS, 2) : null;
      JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEADING, 4, 0));
      for (JToggleButton button : toggles()) {
        button.setMargin(new Insets(2, 5, 2, 5));
        button.addActionListener(event -> refresh());
        buttons.add(button);
      }
      if (part != null) {
        part.addActionListener(event -> refresh());
        buttons.add(part.panel());
      }
      fracture.setToolTipText("Bony contusion and/or nondisplaced fracture");
      edema.setToolTipText("Bone marrow edema, may be related to bony contusion or osteoarthrosis");
      contusion.addActionListener(event -> refresh());
      detailRow.add(buttons, BorderLayout.WEST);
      detailRow.add(extras, BorderLayout.CENTER);
      refresh();
    }

    List<DirectChoiceControl<?>> choices() {
      return part == null ? List.of(contusion) : List.of(contusion, part);
    }

    List<JToggleButton> toggles() {
      return List.of(fracture, edema, cysticChange);
    }

    BoneSelection selection() {
      return new BoneSelection(
          contusion.selectionOr(Degree.NONE),
          fracture.isSelected(),
          edema.isSelected(),
          cysticChange.isSelected(),
          part == null ? BonePart.NONE : part.selectionOr(BonePart.NONE),
          extras.getText());
    }

    Target chordTarget(String name) {
      Map<Character, JToggleButton> keyMap = new LinkedHashMap<>();
      keyMap.put('f', fracture);
      keyMap.put('o', edema);
      keyMap.put('c', cysticChange);
      if (part != null) {
        keyMap.put('h', part.button(BonePart.HEAD));
        keyMap.put('b', part.button(BonePart.BASE));
      }
      return new Target(name, degreeButtons(contusion), keyMap, extras);
    }

    void clearText() {
      extras.setText("");
      refresh();
    }

    void setEnabled(boolean enabled) {
      extras.setEnabled(enabled && selection().hasFinding());
    }

    void refresh() {
      extras.setEnabled(selection().hasFinding());
    }
  }

  private static final class PhalanxControls {
    private final DirectChoiceControl<PhalanxSegment> segment =
        new DirectChoiceControl<>(PHALANX_SEGMENTS, 3);
    private final BoneControls bone = new BoneControls(true);
    private final JPanel segmentAndDegreeRow = new JPanel(new BorderLayout(4, 2));

    PhalanxControls() {
      segmentAndDegreeRow.add(segment.panel(), BorderLayout.NORTH);
      segmentAndDegreeRow.add(bone.contusion.panel(), BorderLayout.CENTER);
    }

    List<DirectChoiceControl<?>> choices() {
      List<DirectChoiceControl<?>> list = new ArrayList<>();
      list.add(segment);
      list.addAll(bone.choices());
      return list;
    }

    List<JToggleButton> toggles() {
      return bone.toggles();
    }

    PhalanxSelection selection() {
      return new PhalanxSelection(segment.selectionOr(PhalanxSegment.NONE), bone.selection());
    }

    Target chordTarget(String name) {
      Target baseTarget = bone.chordTarget(name);
      Map<Character, JToggleButton> keyMap = new LinkedHashMap<>();
      keyMap.put('p', segment.button(PhalanxSegment.PROXIMAL));
      keyMap.put('i', segment.button(PhalanxSegment.MIDDLE));
      keyMap.put('t', segment.button(PhalanxSegment.DISTAL));
      keyMap.putAll(baseTarget.keys());
      return new Target(name, baseTarget.degrees(), keyMap, baseTarget.text());
    }

    void clearText() {
      bone.clearText();
    }

    void setEnabled(boolean enabled) {
      bone.setEnabled(enabled);
    }
  }

  private static final class TendonControls {
    private final DirectChoiceControl<Degree> tenosynovitis = new DirectChoiceControl<>(DEGREES, 4);
    private final JToggleButton extensor = new FindingToggleButton("Extensor");
    private final JTextField extras = ComposerTextEditing.install(new JTextField(6));
    private final JPanel panel = new JPanel(new BorderLayout(4, 2));

    TendonControls() {
      extensor.setMargin(new Insets(2, 5, 2, 5));
      tenosynovitis.addActionListener(event -> refresh());
      JPanel bottom = new JPanel(new BorderLayout(4, 0));
      bottom.add(extensor, BorderLayout.WEST);
      bottom.add(extras, BorderLayout.CENTER);
      panel.add(tenosynovitis.panel(), BorderLayout.NORTH);
      panel.add(bottom, BorderLayout.CENTER);
      refresh();
    }

    TendonSelection selection() {
      return new TendonSelection(
          tenosynovitis.selectionOr(Degree.NONE), extensor.isSelected(), extras.getText());
    }

    Target chordTarget(String name) {
      return new Target(name, degreeButtons(tenosynovitis), keys('e', extensor), extras);
    }

    void clearText() {
      extras.setText("");
      refresh();
    }

    void setEnabled(boolean enabled) {
      extras.setEnabled(enabled && selection().hasFinding());
    }

    void refresh() {
      extras.setEnabled(selection().hasFinding());
    }
  }

  private static final class JointControls {
    private final DirectChoiceControl<JointLevel> level =
        new DirectChoiceControl<>(JOINT_LEVELS, 4);
    private final DirectChoiceControl<EffusionSize> effusion =
        new DirectChoiceControl<>(EFFUSION_SIZES, 2);
    private final JTextField extras = ComposerTextEditing.install(new JTextField(6));
    private final JPanel panel = new JPanel(new BorderLayout(4, 2));

    JointControls() {
      effusion.addActionListener(event -> refresh());
      JPanel bottom = new JPanel(new BorderLayout(4, 0));
      bottom.add(effusion.panel(), BorderLayout.WEST);
      bottom.add(extras, BorderLayout.CENTER);
      panel.add(level.panel(), BorderLayout.NORTH);
      panel.add(bottom, BorderLayout.CENTER);
      refresh();
    }

    List<DirectChoiceControl<?>> choices() {
      return List.of(level, effusion);
    }

    JointSelection selection() {
      return new JointSelection(
          level.selectionOr(JointLevel.NONE),
          effusion.selectionOr(EffusionSize.NONE),
          extras.getText());
    }

    Target chordTarget(String name) {
      return new Target(
          name,
          List.of(effusion.button(EffusionSize.SMALL), effusion.button(EffusionSize.MODERATE)),
          keys(
              'm', level.button(JointLevel.MCP),
              'p', level.button(JointLevel.PIP),
              't', level.button(JointLevel.DIP),
              'c', level.button(JointLevel.CMC)),
          extras);
    }

    void clearText() {
      extras.setText("");
      refresh();
    }

    void setEnabled(boolean enabled) {
      extras.setEnabled(enabled && selection().hasFinding());
    }

    void refresh() {
      extras.setEnabled(selection().hasFinding());
    }
  }
}
