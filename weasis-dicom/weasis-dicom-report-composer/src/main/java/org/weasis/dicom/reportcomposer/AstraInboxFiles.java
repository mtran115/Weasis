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

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.zip.CRC32;
import java.util.zip.ZipFile;
import org.dcm4che3.data.Tag;
import org.dcm4che3.io.DicomInputStream;
import org.weasis.dicom.reportcomposer.MriFindingCatalog.ExamTemplate;

/** Local intake only. Keep identifiers hashed and never use archive names as filesystem paths. */
final class AstraInboxFiles {
  private static final long MAX_MEMBER = 128L << 20;
  private static final long MAX_EXPANDED = 4L << 30;
  private static final int MAX_ENTRIES = 20000;

  record Image(
      String study,
      String series,
      String sop,
      String patient,
      ExamTemplate exam,
      int frames,
      String digest) {}

  @FunctionalInterface
  interface Receiver {
    void accept(Image image, byte[] data) throws IOException;
  }

  private AstraInboxFiles() {}

  static boolean candidate(String name) {
    String n = name.toLowerCase(Locale.ROOT);
    return !n.startsWith(".")
        && !n.equals("dicomdir")
        && (!n.contains(".")
            || n.endsWith(".zip")
            || n.endsWith(".dcm")
            || n.endsWith(".dicom")
            || n.endsWith(".ima")
            || n.matches(".*[.]\\d+"));
  }

  static boolean unfinished(String name) {
    String n = name.toLowerCase(Locale.ROOT);
    return n.endsWith(".part")
        || n.endsWith(".partial")
        || n.endsWith(".crdownload")
        || n.endsWith(".download")
        || n.endsWith(".tmp");
  }

  static void checkRunning() throws IOException {
    if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
  }

  static List<Image> inspect(Path file) throws IOException {
    var images = new ArrayList<Image>();
    read(file, (image, bytes) -> images.add(image));
    return List.copyOf(images);
  }

  static void read(Path file, Receiver receive) throws IOException {
    checkRunning();
    if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) throw new IOException();
    String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
    if (!name.endsWith(".zip")) {
      try (var input = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
        readMember(input, Files.size(file), -1, name, receive);
      }
      return;
    }
    try (var archive = new ZipFile(file.toFile())) {
      if (archive.size() > MAX_ENTRIES) throw new IOException();
      var names = new HashSet<String>();
      long total = 0;
      var entries = archive.entries();
      while (entries.hasMoreElements()) {
        checkRunning();
        var member = entries.nextElement();
        String path = member.getName().replace('\\', '/');
        if (member.isDirectory() || path.startsWith("__MACOSX/")) continue;
        if (path.startsWith("/")
            || path.matches("^[a-zA-Z]:.*")
            || List.of(path.split("/")).contains("..")
            || !names.add(path)) throw new IOException();
        String leaf = path.substring(path.lastIndexOf('/') + 1).toLowerCase(Locale.ROOT);
        if (unfinished(leaf) || leaf.endsWith(".zip")) throw new IOException();
        if (!candidate(leaf)) continue;
        long length = member.getSize();
        if (length < 0 || length > MAX_MEMBER || (total += length) > MAX_EXPANDED)
          throw new IOException();
        try (var input = archive.getInputStream(member)) {
          readMember(input, length, member.getCrc(), leaf, receive);
        }
      }
    }
  }

  private static void readMember(
      InputStream input, long size, long expectedCrc, String name, Receiver receive)
      throws IOException {
    if (size < 0 || size > MAX_MEMBER) throw new IOException();
    byte[] bytes = input.readNBytes((int) size);
    if (bytes.length != size || input.read() != -1) throw new IOException();
    if (expectedCrc >= 0) {
      var checksum = new CRC32();
      checksum.update(bytes);
      if (checksum.getValue() != expectedCrc) throw new IOException();
    }
    boolean dicom =
        bytes.length >= 132
            && bytes[128] == 'D'
            && bytes[129] == 'I'
            && bytes[130] == 'C'
            && bytes[131] == 'M';
    // Extensionless scanner files can also be raw DICOM datasets starting with group 0008.
    if (!dicom
        && !name.endsWith(".dcm")
        && !name.endsWith(".dicom")
        && !name.endsWith(".ima")
        && !(bytes.length >= 8 && bytes[0] == 8 && bytes[1] == 0)) return;
    try (var in = new DicomInputStream(new ByteArrayInputStream(bytes))) {
      in.setIncludeBulkData(DicomInputStream.IncludeBulkData.NO);
      in.setAllocateLimit(1024 * 1024);
      var attrs = in.readDatasetUntilPixelData();
      if (!"MR".equals(attrs.getString(Tag.Modality))
          || !AstraStudy.mrStorage(attrs.getString(Tag.SOPClassUID))) return;
      String study = attrs.getString(Tag.StudyInstanceUID, "");
      String series = attrs.getString(Tag.SeriesInstanceUID, "");
      String sop = attrs.getString(Tag.SOPInstanceUID, "");
      int frames = attrs.getInt(Tag.NumberOfFrames, 1);
      if (study.isBlank()
          || series.isBlank()
          || sop.isBlank()
          || frames < 1
          || in.tag() != Tag.PixelData
          || in.length() == 0
          || in.length() > bytes.length - in.getPosition()) throw new IOException();
      if (in.length() == -1) {
        // A fragment stream must have a sequence delimiter. Read its structure without decoding.
        boolean end = false;
        while (in.getPosition() < bytes.length) {
          in.readHeader();
          if (in.tag() == Tag.SequenceDelimitationItem && in.length() == 0) {
            end = true;
            break;
          }
          if (in.tag() != Tag.Item || in.length() < 0) throw new IOException();
          in.skipFully(in.length());
        }
        if (!end) throw new IOException();
      }
      var exam =
          MriFindingCatalog.inferExam(attrs.getString(Tag.StudyDescription, ""))
              .or(() -> MriFindingCatalog.inferExam(attrs.getString(Tag.BodyPartExamined, "")))
              .or(() -> MriFindingCatalog.inferExam(attrs.getString(Tag.ProtocolName, "")))
              .orElse(ExamTemplate.GENERAL);
      String patient = attrs.getString(Tag.PatientID, "");
      receive.accept(
          new Image(
              AiReports.hash(study),
              AiReports.hash(series),
              AiReports.hash(sop),
              patient.isBlank() ? "" : AiReports.hash(patient),
              exam,
              frames,
              AstraEvidence.digest(bytes)),
          bytes);
    }
  }
}
