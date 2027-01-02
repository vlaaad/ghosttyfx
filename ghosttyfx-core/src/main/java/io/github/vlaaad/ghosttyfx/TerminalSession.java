package io.github.vlaaad.ghosttyfx;

import java.lang.foreign.Arena;
import java.lang.foreign.MemoryLayout;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SegmentAllocator;
import java.lang.foreign.ValueLayout;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.regex.MatchResult;

import io.github.vlaaad.ghostty.bindings.GhosttyBuffer;
import io.github.vlaaad.ghostty.bindings.GhosttyColorRgb;
import io.github.vlaaad.ghostty.bindings.GhosttyDeviceAttributes;
import io.github.vlaaad.ghostty.bindings.GhosttyDeviceAttributesPrimary;
import io.github.vlaaad.ghostty.bindings.GhosttyDeviceAttributesSecondary;
import io.github.vlaaad.ghostty.bindings.GhosttyDeviceAttributesTertiary;
import io.github.vlaaad.ghostty.bindings.GhosttyGridRef;
import io.github.vlaaad.ghostty.bindings.GhosttyMouseEncoderSize;
import io.github.vlaaad.ghostty.bindings.GhosttyMousePosition;
import io.github.vlaaad.ghostty.bindings.GhosttyPoint;
import io.github.vlaaad.ghostty.bindings.GhosttyPointCoordinate;
import io.github.vlaaad.ghostty.bindings.GhosttyPointValue;
import io.github.vlaaad.ghostty.bindings.GhosttyRenderStateColors;
import io.github.vlaaad.ghostty.bindings.GhosttyRenderStateCursor;
import io.github.vlaaad.ghostty.bindings.GhosttyRenderStateOverscan;
import io.github.vlaaad.ghostty.bindings.GhosttySelection;
import io.github.vlaaad.ghostty.bindings.GhosttySelectionBuffer;
import io.github.vlaaad.ghostty.bindings.GhosttySelectionGestureGeometry;
import io.github.vlaaad.ghostty.bindings.GhosttySizeReportSize;
import io.github.vlaaad.ghostty.bindings.GhosttyString;
import io.github.vlaaad.ghostty.bindings.GhosttyStyle;
import io.github.vlaaad.ghostty.bindings.GhosttyStyleColor;
import io.github.vlaaad.ghostty.bindings.GhosttyStyleColorValue;
import io.github.vlaaad.ghostty.bindings.GhosttySurfacePosition;
import io.github.vlaaad.ghostty.bindings.GhosttyTerminalBellFn;
import io.github.vlaaad.ghostty.bindings.GhosttyTerminalColorSchemeFn;
import io.github.vlaaad.ghostty.bindings.GhosttyTerminalDesktopNotification;
import io.github.vlaaad.ghostty.bindings.GhosttyTerminalDesktopNotificationFn;
import io.github.vlaaad.ghostty.bindings.GhosttyTerminalDeviceAttributesFn;
import io.github.vlaaad.ghostty.bindings.GhosttyTerminalModeConfig;
import io.github.vlaaad.ghostty.bindings.GhosttyTerminalPwdChangedFn;
import io.github.vlaaad.ghostty.bindings.GhosttyTerminalProgressReport;
import io.github.vlaaad.ghostty.bindings.GhosttyTerminalProgressReportFn;
import io.github.vlaaad.ghostty.bindings.GhosttyTerminalRenderHoldFn;
import io.github.vlaaad.ghostty.bindings.GhosttyTerminalScrollViewport;
import io.github.vlaaad.ghostty.bindings.GhosttyTerminalScrollViewportValue;
import io.github.vlaaad.ghostty.bindings.GhosttyTerminalScrollbar;
import io.github.vlaaad.ghostty.bindings.GhosttyTerminalSemanticPrompt;
import io.github.vlaaad.ghostty.bindings.GhosttyTerminalSemanticPromptFn;
import io.github.vlaaad.ghostty.bindings.GhosttyTerminalSizeFn;
import io.github.vlaaad.ghostty.bindings.GhosttyTerminalTitleChangedFn;
import io.github.vlaaad.ghostty.bindings.GhosttyTerminalWritePtyFn;
import io.github.vlaaad.ghostty.bindings.GhosttyTerminalXtversionFn;
import io.github.vlaaad.ghostty.bindings.ghostty_vt_h;
import javafx.application.ColorScheme;
import javafx.application.Platform;
import javafx.scene.Cursor;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.image.Image;
import javafx.scene.image.PixelBuffer;
import javafx.scene.image.PixelFormat;
import javafx.scene.image.WritableImage;
import javafx.scene.paint.Color;

final class TerminalSession implements AutoCloseable {

    private static final int GHOSTTY_SUCCESS = 0;
    private static final int MAX_GRAPHEME_CODEPOINTS = 16;
    /// Cells searched for links on each side of the viewport in a line that continues outside of it.
    private static final int LINK_CONTEXT_CELLS = 2048;
    private static final short GRAPHEME_CLUSTER_MODE = 2027;
    private static final short SYNCHRONIZED_OUTPUT_MODE = 2026;
    private static final int KEY_BUFFER_SIZE = 256;
    private static final int CURSOR_STYLE_BAR = 0;
    private static final int CURSOR_STYLE_UNDERLINE = 2;
    private static final int CURSOR_STYLE_BLOCK_HOLLOW = 3;
    private static final int PALETTE_SIZE = 256;
    private static final int MAX_GHOSTTY_DIMENSION = 0xFFFF;
    private static final long INITIAL_MAX_SCROLLBACK = 10_000_000;
    private static final Map<Integer, ShellState.PromptKind> PROMPT_KINDS = Map.of(
            ghostty_vt_h.GHOSTTY_SEMANTIC_PROMPT_PROMPT_PRIMARY(), ShellState.PromptKind.PRIMARY,
            ghostty_vt_h.GHOSTTY_SEMANTIC_PROMPT_PROMPT_RIGHT(), ShellState.PromptKind.RIGHT,
            ghostty_vt_h.GHOSTTY_SEMANTIC_PROMPT_PROMPT_CONTINUATION(), ShellState.PromptKind.CONTINUATION,
            ghostty_vt_h.GHOSTTY_SEMANTIC_PROMPT_PROMPT_SECONDARY(), ShellState.PromptKind.SECONDARY);
    private static final Map<Integer, Cursor> MOUSE_CURSORS = Map.ofEntries(
            Map.entry(ghostty_vt_h.GHOSTTY_MOUSE_SHAPE_DEFAULT(), Cursor.DEFAULT),
            Map.entry(ghostty_vt_h.GHOSTTY_MOUSE_SHAPE_POINTER(), Cursor.HAND),
            Map.entry(ghostty_vt_h.GHOSTTY_MOUSE_SHAPE_TEXT(), Cursor.TEXT),
            Map.entry(ghostty_vt_h.GHOSTTY_MOUSE_SHAPE_CROSSHAIR(), Cursor.CROSSHAIR),
            Map.entry(ghostty_vt_h.GHOSTTY_MOUSE_SHAPE_WAIT(), Cursor.WAIT),
            Map.entry(ghostty_vt_h.GHOSTTY_MOUSE_SHAPE_GRAB(), Cursor.OPEN_HAND),
            Map.entry(ghostty_vt_h.GHOSTTY_MOUSE_SHAPE_GRABBING(), Cursor.CLOSED_HAND),
            Map.entry(ghostty_vt_h.GHOSTTY_MOUSE_SHAPE_MOVE(), Cursor.MOVE),
            Map.entry(ghostty_vt_h.GHOSTTY_MOUSE_SHAPE_ALL_SCROLL(), Cursor.MOVE),
            Map.entry(ghostty_vt_h.GHOSTTY_MOUSE_SHAPE_COL_RESIZE(), Cursor.H_RESIZE),
            Map.entry(ghostty_vt_h.GHOSTTY_MOUSE_SHAPE_ROW_RESIZE(), Cursor.V_RESIZE),
            Map.entry(ghostty_vt_h.GHOSTTY_MOUSE_SHAPE_EW_RESIZE(), Cursor.H_RESIZE),
            Map.entry(ghostty_vt_h.GHOSTTY_MOUSE_SHAPE_NS_RESIZE(), Cursor.V_RESIZE),
            Map.entry(ghostty_vt_h.GHOSTTY_MOUSE_SHAPE_N_RESIZE(), Cursor.N_RESIZE),
            Map.entry(ghostty_vt_h.GHOSTTY_MOUSE_SHAPE_E_RESIZE(), Cursor.E_RESIZE),
            Map.entry(ghostty_vt_h.GHOSTTY_MOUSE_SHAPE_S_RESIZE(), Cursor.S_RESIZE),
            Map.entry(ghostty_vt_h.GHOSTTY_MOUSE_SHAPE_W_RESIZE(), Cursor.W_RESIZE),
            Map.entry(ghostty_vt_h.GHOSTTY_MOUSE_SHAPE_NE_RESIZE(), Cursor.NE_RESIZE),
            Map.entry(ghostty_vt_h.GHOSTTY_MOUSE_SHAPE_NW_RESIZE(), Cursor.NW_RESIZE),
            Map.entry(ghostty_vt_h.GHOSTTY_MOUSE_SHAPE_SE_RESIZE(), Cursor.SE_RESIZE),
            Map.entry(ghostty_vt_h.GHOSTTY_MOUSE_SHAPE_SW_RESIZE(), Cursor.SW_RESIZE));
    private static final ValueLayout.OfInt RGBA = ValueLayout.JAVA_INT_UNALIGNED.withOrder(ByteOrder.BIG_ENDIAN);
    private static final long KITTY_IMAGE_STORAGE_LIMIT = 128L * 1024 * 1024;
    private static final long KITTY_APC_MAX_BYTES = 65L * 1024 * 1024;
    private static final double BLOCK_CURSOR_ALPHA = 0.5;
    private static final byte[] XTVERSION_BYTES = "ghosttyfx".getBytes(StandardCharsets.UTF_8);
    private static final Comparator<KittyPlacement> KITTY_PLACEMENT_ORDER = Comparator
            .comparingInt(KittyPlacement::layer)
            .thenComparingInt(KittyPlacement::z)
            .thenComparing(KittyPlacement::imageId, Integer::compareUnsigned);
    private static final long SELECTION_REPEAT_INTERVAL_NS = 500_000_000L;
    private static final Allocator RENDER_STATE_ALLOCATOR = new Allocator() {
        @Override
        public int allocate(MemorySegment allocator, MemorySegment out) {
            return ghostty_vt_h.ghostty_render_state_new(allocator, out);
        }
    };
    private static final Allocator RENDER_STATE_ROW_ITERATOR_ALLOCATOR = new Allocator() {
        @Override
        public int allocate(MemorySegment allocator, MemorySegment out) {
            return ghostty_vt_h.ghostty_render_state_row_iterator_new(allocator, out);
        }
    };
    private static final Allocator RENDER_STATE_ROW_CELLS_ALLOCATOR = new Allocator() {
        @Override
        public int allocate(MemorySegment allocator, MemorySegment out) {
            return ghostty_vt_h.ghostty_render_state_row_cells_new(allocator, out);
        }
    };
    private static final Allocator IMAGE_ITERATOR_ALLOCATOR = new Allocator() {
        @Override
        public int allocate(MemorySegment allocator, MemorySegment out) {
            return ghostty_vt_h.ghostty_render_state_image_iterator_new(allocator, out);
        }
    };
    private static final Allocator KEY_ENCODER_ALLOCATOR = new Allocator() {
        @Override
        public int allocate(MemorySegment allocator, MemorySegment out) {
            return ghostty_vt_h.ghostty_key_encoder_new(allocator, out);
        }
    };
    private static final Allocator KEY_EVENT_ALLOCATOR = new Allocator() {
        @Override
        public int allocate(MemorySegment allocator, MemorySegment out) {
            return ghostty_vt_h.ghostty_key_event_new(allocator, out);
        }
    };
    private static final Allocator MOUSE_ENCODER_ALLOCATOR = new Allocator() {
        @Override
        public int allocate(MemorySegment allocator, MemorySegment out) {
            return ghostty_vt_h.ghostty_mouse_encoder_new(allocator, out);
        }
    };
    private static final Allocator MOUSE_EVENT_ALLOCATOR = new Allocator() {
        @Override
        public int allocate(MemorySegment allocator, MemorySegment out) {
            return ghostty_vt_h.ghostty_mouse_event_new(allocator, out);
        }
    };
    private static final Allocator SELECTION_GESTURE_ALLOCATOR = new Allocator() {
        @Override
        public int allocate(MemorySegment allocator, MemorySegment out) {
            return ghostty_vt_h.ghostty_selection_gesture_new(allocator, out);
        }
    };

    private final AtomicBoolean closed = new AtomicBoolean();
    private final Arena callbackArena = Arena.ofShared();
    private final MemorySegment cursorSnapshot = GhosttyRenderStateCursor.allocate(callbackArena);
    private final MemorySegment terminal;
    private final MemorySegment search;
    private final MemorySegment renderState;
    private final MemorySegment rowIterator;
    private final MemorySegment rowCells;
    private final MemorySegment linkRowIterator;
    private final MemorySegment linkRowCells;
    private final MemorySegment imageIterator;
    private final MemorySegment keyEncoder;
    private final MemorySegment keyEvent;
    private final MemorySegment mouseEncoder;
    private final MemorySegment mouseEvent;
    private final MemorySegment selectionGesture;
    private final MemorySegment selectionFormatter;
    private final MemorySegment xtversionString;
    private final ArrayList<Color> builtInPalette = new ArrayList<>(PALETTE_SIZE);
    private Map<Integer, KittyImage> kittyImageCache = Map.of();
    private final Consumer<byte[]> terminalInput;
    private final Consumer<String> titleChanged;
    private final Consumer<String> pwdChanged;
    private final Consumer<Notification> notification;
    private final Consumer<Progress> progress;
    private final Consumer<ShellState> shellStateChanged;
    private final Runnable bell;
    private final Consumer<Boolean> renderHold;
    private Size size;
    private int physicalCellWidthPx;
    private int physicalCellHeightPx;
    private long placementGeneration;
    private List<KittyPlacement> placements;
    private CachedLinks cachedLinks;
    private Progress currentProgress;
    private boolean renderHeld;
    private double scrollOffsetRows;
    private long lastSelectionPressNanos;

    TerminalSession(
            int initialColumns,
            int initialRows,
            TerminalView.FontMetrics initialFontMetrics,
            Consumer<byte[]> terminalInput,
            Consumer<String> titleChanged,
            Consumer<String> pwdChanged,
            Consumer<Notification> notification,
            Consumer<Progress> progress,
            Consumer<ShellState> shellStateChanged,
            Runnable bell,
            Consumer<Boolean> renderHold) {
        this.terminalInput = terminalInput;
        this.titleChanged = titleChanged;
        this.pwdChanged = pwdChanged;
        this.notification = notification;
        this.progress = progress;
        this.shellStateChanged = shellStateChanged;
        this.bell = bell;
        this.renderHold = renderHold;
        size = new Size(
                initialColumns,
                initialRows,
                initialColumns * initialFontMetrics.cellWidthPx(),
                initialRows * initialFontMetrics.cellHeightPx());
        physicalCellWidthPx = initialFontMetrics.cellWidthPx();
        physicalCellHeightPx = initialFontMetrics.cellHeightPx();
        xtversionString = GhosttyString.allocate(callbackArena);
        GhosttyString.ptr(xtversionString, callbackArena.allocateFrom(ValueLayout.JAVA_BYTE, XTVERSION_BYTES));
        GhosttyString.len(xtversionString, XTVERSION_BYTES.length);

        try (var arena = Arena.ofConfined()) {
            var terminalPointer = arena.allocate(ValueLayout.ADDRESS);
            requireGhosttySuccess(
                    ghostty_vt_h.ghostty_terminal_new(
                            MemorySegment.NULL,
                            terminalPointer,
                            (short) initialColumns,
                            (short) initialRows),
                    "ghostty_terminal_new");
            terminal = terminalPointer.get(ValueLayout.ADDRESS, 0);
            var searchPointer = arena.allocate(ValueLayout.ADDRESS);
            requireGhosttySuccess(ghostty_vt_h.ghostty_search_new(MemorySegment.NULL, searchPointer, terminal), "ghostty_search_new");
            search = searchPointer.get(ValueLayout.ADDRESS, 0);
            var scrollbackLimit = arena.allocate(ValueLayout.JAVA_LONG);
            scrollbackLimit.set(ValueLayout.JAVA_LONG, 0, INITIAL_MAX_SCROLLBACK);
            requireGhosttySuccess(
                    ghostty_vt_h.ghostty_terminal_set(
                            terminal,
                            ghostty_vt_h.GHOSTTY_TERMINAL_OPT_SCROLLBACK_MAX_BYTES(),
                            scrollbackLimit),
                    "ghostty_terminal_set(scrollback_max_bytes)");
            var mode = GhosttyTerminalModeConfig.allocate(arena);
            GhosttyTerminalModeConfig.mode(mode, GRAPHEME_CLUSTER_MODE);
            GhosttyTerminalModeConfig.value(mode, true);
            requireGhosttySuccess(
                    ghostty_vt_h.ghostty_terminal_set(
                            terminal,
                            ghostty_vt_h.GHOSTTY_TERMINAL_OPT_MODE_DEFAULT(),
                            mode),
                    "ghostty_terminal_set(mode_default)");

            renderState = newAddress(arena, "ghostty_render_state_new", RENDER_STATE_ALLOCATOR);
            var overscan = GhosttyRenderStateOverscan.allocate(arena);
            // A fractional Canvas remainder plus a fractional scroll can reveal two extra rows.
            GhosttyRenderStateOverscan.below(overscan, (short) 2);
            requireGhosttySuccess(
                    ghostty_vt_h.ghostty_render_state_set(renderState, ghostty_vt_h.GHOSTTY_RENDER_STATE_OPT_OVERSCAN(), overscan),
                    "ghostty_render_state_set(overscan)");
            rowIterator = newAddress(arena, "ghostty_render_state_row_iterator_new", RENDER_STATE_ROW_ITERATOR_ALLOCATOR);
            rowCells = newAddress(arena, "ghostty_render_state_row_cells_new", RENDER_STATE_ROW_CELLS_ALLOCATOR);
            linkRowIterator = newAddress(arena, "ghostty_render_state_row_iterator_new", RENDER_STATE_ROW_ITERATOR_ALLOCATOR);
            linkRowCells = newAddress(arena, "ghostty_render_state_row_cells_new", RENDER_STATE_ROW_CELLS_ALLOCATOR);
            imageIterator = newAddress(arena, "ghostty_render_state_image_iterator_new", IMAGE_ITERATOR_ALLOCATOR);
            keyEncoder = newAddress(arena, "ghostty_key_encoder_new", KEY_ENCODER_ALLOCATOR);
            keyEvent = newAddress(arena, "ghostty_key_event_new", KEY_EVENT_ALLOCATOR);
            mouseEncoder = newAddress(arena, "ghostty_mouse_encoder_new", MOUSE_ENCODER_ALLOCATOR);
            var enabled = arena.allocate(ValueLayout.JAVA_BOOLEAN);
            enabled.set(ValueLayout.JAVA_BOOLEAN, 0, true);
            requireGhosttySuccess(
                    ghostty_vt_h.ghostty_mouse_encoder_set(mouseEncoder, ghostty_vt_h.GHOSTTY_MOUSE_ENCODER_OPT_TRACK_LAST_CELL(), enabled),
                    "ghostty_mouse_encoder_set(track_last_cell)");
            mouseEvent = newAddress(arena, "ghostty_mouse_event_new", MOUSE_EVENT_ALLOCATOR);
            selectionGesture = newAddress(arena, "ghostty_selection_gesture_new", SELECTION_GESTURE_ALLOCATOR);
            selectionFormatter = newAddress(arena, "ghostty_formatter_terminal_new",
                    (allocator, out) -> ghostty_vt_h.ghostty_formatter_terminal_new(allocator, out, terminal));
            requireGhosttySuccess(
                    ghostty_vt_h.ghostty_formatter_set(selectionFormatter, ghostty_vt_h.GHOSTTY_FORMATTER_OPT_UNWRAP(), enabled),
                    "ghostty_formatter_set(unwrap)");

            requireGhosttySuccess(
                    ghostty_vt_h.ghostty_terminal_resize(
                            terminal,
                            (short) initialColumns,
                            (short) initialRows,
                            initialFontMetrics.cellWidthPx(),
                            initialFontMetrics.cellHeightPx()),
                    "ghostty_terminal_resize");
            configureKittyGraphics(arena);
            setDefaultCursorStyle();
            setCursorBlinking(true);
            var palette = GhosttyColorRgb.allocateArray(PALETTE_SIZE, arena);
            requireGhosttySuccess(
                    ghostty_vt_h.ghostty_terminal_get(
                            terminal,
                            ghostty_vt_h.GHOSTTY_TERMINAL_DATA_COLOR_PALETTE_DEFAULT(),
                            palette),
                    "ghostty_terminal_get(color_palette_default)");
            for (var i = 0; i < PALETTE_SIZE; i++) {
                builtInPalette.add(toFxColor(GhosttyColorRgb.asSlice(palette, i)));
            }
        }
        requireGhosttySuccess(
                ghostty_vt_h.ghostty_terminal_set(
                        terminal,
                        ghostty_vt_h.GHOSTTY_TERMINAL_OPT_WRITE_PTY(),
                        GhosttyTerminalWritePtyFn.allocate(this::writePty, callbackArena)),
                "ghostty_terminal_set");
        requireGhosttySuccess(
                ghostty_vt_h.ghostty_terminal_set(
                        terminal,
                        ghostty_vt_h.GHOSTTY_TERMINAL_OPT_SIZE(),
                        GhosttyTerminalSizeFn.allocate(this::reportSize, callbackArena)),
                "ghostty_terminal_set");
        requireGhosttySuccess(
                ghostty_vt_h.ghostty_terminal_set(
                        terminal,
                        ghostty_vt_h.GHOSTTY_TERMINAL_OPT_DEVICE_ATTRIBUTES(),
                        GhosttyTerminalDeviceAttributesFn.allocate(this::reportDeviceAttributes, callbackArena)),
                "ghostty_terminal_set");
        requireGhosttySuccess(
                ghostty_vt_h.ghostty_terminal_set(
                        terminal,
                        ghostty_vt_h.GHOSTTY_TERMINAL_OPT_COLOR_SCHEME(),
                        GhosttyTerminalColorSchemeFn.allocate(this::reportColorScheme, callbackArena)),
                "ghostty_terminal_set");
        requireGhosttySuccess(
                ghostty_vt_h.ghostty_terminal_set(
                        terminal,
                        ghostty_vt_h.GHOSTTY_TERMINAL_OPT_XTVERSION(),
                        GhosttyTerminalXtversionFn.allocate(this::reportXtversion, callbackArena)),
                "ghostty_terminal_set");
        requireGhosttySuccess(
                ghostty_vt_h.ghostty_terminal_set(
                        terminal,
                        ghostty_vt_h.GHOSTTY_TERMINAL_OPT_TITLE_CHANGED(),
                        GhosttyTerminalTitleChangedFn.allocate(this::reportTitleChanged, callbackArena)),
                "ghostty_terminal_set");
        requireGhosttySuccess(
                ghostty_vt_h.ghostty_terminal_set(
                        terminal,
                        ghostty_vt_h.GHOSTTY_TERMINAL_OPT_PWD_CHANGED(),
                        GhosttyTerminalPwdChangedFn.allocate(this::reportPwdChanged, callbackArena)),
                "ghostty_terminal_set");
        requireGhosttySuccess(
                ghostty_vt_h.ghostty_terminal_set(
                        terminal,
                        ghostty_vt_h.GHOSTTY_TERMINAL_OPT_DESKTOP_NOTIFICATION(),
                        GhosttyTerminalDesktopNotificationFn.allocate(this::reportNotification, callbackArena)),
                "ghostty_terminal_set");
        requireGhosttySuccess(
                ghostty_vt_h.ghostty_terminal_set(
                        terminal,
                        ghostty_vt_h.GHOSTTY_TERMINAL_OPT_PROGRESS_REPORT(),
                        GhosttyTerminalProgressReportFn.allocate(this::reportProgress, callbackArena)),
                "ghostty_terminal_set");
        requireGhosttySuccess(
                ghostty_vt_h.ghostty_terminal_set(
                        terminal,
                        ghostty_vt_h.GHOSTTY_TERMINAL_OPT_SEMANTIC_PROMPT(),
                        GhosttyTerminalSemanticPromptFn.allocate(this::reportShellState, callbackArena)),
                "ghostty_terminal_set(semantic_prompt)");
        requireGhosttySuccess(
                ghostty_vt_h.ghostty_terminal_set(
                        terminal,
                        ghostty_vt_h.GHOSTTY_TERMINAL_OPT_BELL(),
                        GhosttyTerminalBellFn.allocate((_, _) -> this.bell.run(), callbackArena)),
                "ghostty_terminal_set");
        requireGhosttySuccess(
                ghostty_vt_h.ghostty_terminal_set(
                        terminal,
                        ghostty_vt_h.GHOSTTY_TERMINAL_OPT_RENDER_HOLD(),
                        GhosttyTerminalRenderHoldFn.allocate(this::reportRenderHold, callbackArena)),
                "ghostty_terminal_set(render_hold)");
        updateRenderState();
    }

    boolean renderHeld() {
        return renderHeld;
    }

    void releaseRenderHold() {
        if (!renderHeld) {
            return;
        }
        try (var arena = Arena.ofConfined()) {
            var mode = GhosttyTerminalModeConfig.allocate(arena);
            GhosttyTerminalModeConfig.mode(mode, SYNCHRONIZED_OUTPUT_MODE);
            GhosttyTerminalModeConfig.value(mode, false);
            requireGhosttySuccess(
                    ghostty_vt_h.ghostty_terminal_set(terminal, ghostty_vt_h.GHOSTTY_TERMINAL_OPT_MODE(), mode),
                    "ghostty_terminal_set(mode)");
        }
        // Setting the mode directly does not invoke the native callback.
        reportRenderHold(terminal, MemorySegment.NULL, false);
    }

    private void reportRenderHold(MemorySegment terminal, MemorySegment userdata, boolean held) {
        try {
            renderHeld = false;
            clearLinkCache();
            updateRenderState();
            try {
                // Draw at this exact VT boundary, before later bytes can change images or links.
                renderHold.accept(held);
            } finally {
                renderHeld = held;
            }
        } catch (Throwable _) {
            // Exceptions must not escape an FFM upcall.
        }
    }

    void applyTheme(TerminalTheme theme) {
        try (var arena = Arena.ofConfined()) {
            var background = toNativeColor(theme.background(), arena);
            var foreground = toNativeColor(theme.foreground(), arena);
            var cursor = toNativeColor(theme.cursorColor(), arena);
            requireGhosttySuccess(
                    ghostty_vt_h.ghostty_terminal_set(
                            terminal,
                            ghostty_vt_h.GHOSTTY_TERMINAL_OPT_COLOR_BACKGROUND(),
                            background),
                    "ghostty_terminal_set(color_background)");
            requireGhosttySuccess(
                    ghostty_vt_h.ghostty_terminal_set(
                            terminal,
                            ghostty_vt_h.GHOSTTY_TERMINAL_OPT_COLOR_FOREGROUND(),
                            foreground),
                    "ghostty_terminal_set(color_foreground)");
            requireGhosttySuccess(
                    ghostty_vt_h.ghostty_terminal_set(
                            terminal,
                            ghostty_vt_h.GHOSTTY_TERMINAL_OPT_COLOR_CURSOR(),
                            cursor),
                    "ghostty_terminal_set(color_cursor)");
            requireGhosttySuccess(
                    ghostty_vt_h.ghostty_terminal_set(
                            terminal,
                            ghostty_vt_h.GHOSTTY_TERMINAL_OPT_COLOR_PALETTE(),
                            theme.palette().isEmpty() ? MemorySegment.NULL : nativePalette(theme, arena)),
                    "ghostty_terminal_set(color_palette)");
        }
        updateRenderState();
    }

    void setCursorBlinking(boolean value) {
        try (var arena = Arena.ofConfined()) {
            var blink = arena.allocate(ValueLayout.JAVA_BOOLEAN);
            blink.set(ValueLayout.JAVA_BOOLEAN, 0, value);
            requireGhosttySuccess(
                    ghostty_vt_h.ghostty_terminal_set(
                            terminal,
                            ghostty_vt_h.GHOSTTY_TERMINAL_OPT_DEFAULT_CURSOR_BLINK(),
                            blink),
                    "ghostty_terminal_set(default_cursor_blink)");
        }
        updateRenderState();
    }

    private void setDefaultCursorStyle() {
        try (var arena = Arena.ofConfined()) {
            var style = arena.allocate(ValueLayout.JAVA_INT);
            style.set(ValueLayout.JAVA_INT, 0, ghostty_vt_h.GHOSTTY_CURSOR_STYLE_BLOCK());
            requireGhosttySuccess(
                    ghostty_vt_h.ghostty_terminal_set(
                            terminal,
                            ghostty_vt_h.GHOSTTY_TERMINAL_OPT_DEFAULT_CURSOR_STYLE(),
                            style),
                    "ghostty_terminal_set(default_cursor_style)");
        }
    }

    private void configureKittyGraphics(Arena arena) {
        var storageLimit = arena.allocate(ValueLayout.JAVA_LONG);
        storageLimit.set(ValueLayout.JAVA_LONG, 0, KITTY_IMAGE_STORAGE_LIMIT);
        requireGhosttySuccess(
                ghostty_vt_h.ghostty_terminal_set(
                        terminal,
                        ghostty_vt_h.GHOSTTY_TERMINAL_OPT_KITTY_IMAGE_STORAGE_LIMIT(),
                        storageLimit),
                "ghostty_terminal_set(kitty_image_storage_limit)");

        var disabled = arena.allocate(ValueLayout.JAVA_BOOLEAN);
        disabled.set(ValueLayout.JAVA_BOOLEAN, 0, false);
        requireGhosttySuccess(
                ghostty_vt_h.ghostty_terminal_set(
                        terminal,
                        ghostty_vt_h.GHOSTTY_TERMINAL_OPT_KITTY_IMAGE_MEDIUM_FILE(),
                        disabled),
                "ghostty_terminal_set(kitty_image_medium_file)");
        requireGhosttySuccess(
                ghostty_vt_h.ghostty_terminal_set(
                        terminal,
                        ghostty_vt_h.GHOSTTY_TERMINAL_OPT_KITTY_IMAGE_MEDIUM_TEMP_FILE(),
                        MemorySegment.NULL),
                "ghostty_terminal_set(kitty_image_medium_temp_file)");
        requireGhosttySuccess(
                ghostty_vt_h.ghostty_terminal_set(
                        terminal,
                        ghostty_vt_h.GHOSTTY_TERMINAL_OPT_KITTY_IMAGE_MEDIUM_SHARED_MEM(),
                        disabled),
                "ghostty_terminal_set(kitty_image_medium_shared_mem)");

        var apcLimit = arena.allocate(ValueLayout.JAVA_LONG);
        apcLimit.set(ValueLayout.JAVA_LONG, 0, KITTY_APC_MAX_BYTES);
        requireGhosttySuccess(
                ghostty_vt_h.ghostty_terminal_set(
                        terminal,
                        ghostty_vt_h.GHOSTTY_TERMINAL_OPT_APC_MAX_BYTES_KITTY(),
                        apcLimit),
                "ghostty_terminal_set(apc_max_bytes_kitty)");
    }

    private void writePty(MemorySegment terminal, MemorySegment userdata, MemorySegment data, long length) {
        if (length == 0) {
            return;
        }
        terminalInput.accept(data.reinterpret(length).toArray(ValueLayout.JAVA_BYTE));
    }

    private boolean reportSize(MemorySegment terminal, MemorySegment userdata, MemorySegment outSize) {
        var sizeReport = outSize.reinterpret(GhosttySizeReportSize.sizeof());
        var currentSize = size;
        GhosttySizeReportSize.rows(sizeReport, (short) currentSize.rows());
        GhosttySizeReportSize.columns(sizeReport, (short) currentSize.columns());
        GhosttySizeReportSize.cell_width(sizeReport, physicalCellWidthPx);
        GhosttySizeReportSize.cell_height(sizeReport, physicalCellHeightPx);
        return true;
    }

    private boolean reportDeviceAttributes(MemorySegment terminal, MemorySegment userdata, MemorySegment outAttributes) {
        var attributes = outAttributes.reinterpret(GhosttyDeviceAttributes.sizeof());
        var primary = GhosttyDeviceAttributes.primary(attributes);
        GhosttyDeviceAttributesPrimary.conformance_level(primary, (short) ghostty_vt_h.GHOSTTY_DA_CONFORMANCE_VT220());
        GhosttyDeviceAttributesPrimary.features(primary, 0, (short) ghostty_vt_h.GHOSTTY_DA_FEATURE_COLUMNS_132());
        GhosttyDeviceAttributesPrimary.features(primary, 1, (short) ghostty_vt_h.GHOSTTY_DA_FEATURE_SELECTIVE_ERASE());
        GhosttyDeviceAttributesPrimary.features(primary, 2, (short) ghostty_vt_h.GHOSTTY_DA_FEATURE_ANSI_COLOR());
        GhosttyDeviceAttributesPrimary.num_features(primary, 3);

        var secondary = GhosttyDeviceAttributes.secondary(attributes);
        GhosttyDeviceAttributesSecondary.device_type(secondary, (short) ghostty_vt_h.GHOSTTY_DA_DEVICE_TYPE_VT220());
        GhosttyDeviceAttributesSecondary.firmware_version(secondary, (short) 1);
        GhosttyDeviceAttributesSecondary.rom_cartridge(secondary, (short) 0);

        var tertiary = GhosttyDeviceAttributes.tertiary(attributes);
        GhosttyDeviceAttributesTertiary.unit_id(tertiary, 0);
        return true;
    }

    private boolean reportColorScheme(MemorySegment terminal, MemorySegment userdata, MemorySegment outScheme) {
        var scheme = Platform.getPreferences().getColorScheme();
        if (scheme == null) {
            return false;
        }

        outScheme.set(
                ValueLayout.JAVA_INT,
                0,
                scheme == ColorScheme.DARK
                        ? ghostty_vt_h.GHOSTTY_COLOR_SCHEME_DARK()
                        : ghostty_vt_h.GHOSTTY_COLOR_SCHEME_LIGHT());
        return true;
    }

    private MemorySegment reportXtversion(MemorySegment terminal, MemorySegment userdata) {
        return xtversionString;
    }

    private void reportTitleChanged(MemorySegment terminal, MemorySegment userdata) {
        try (var arena = Arena.ofConfined()) {
            var title = GhosttyString.allocate(arena);
            if (ghostty_vt_h.ghostty_terminal_get(
                    this.terminal,
                    ghostty_vt_h.GHOSTTY_TERMINAL_DATA_TITLE(),
                    title) == GHOSTTY_SUCCESS) {
                titleChanged.accept(toJavaString(title));
            }
        }
    }

    private void reportPwdChanged(MemorySegment terminal, MemorySegment userdata) {
        try (var arena = Arena.ofConfined()) {
            var pwd = GhosttyString.allocate(arena);
            if (ghostty_vt_h.ghostty_terminal_get(
                    this.terminal,
                    ghostty_vt_h.GHOSTTY_TERMINAL_DATA_PWD(),
                    pwd) == GHOSTTY_SUCCESS) {
                pwdChanged.accept(toJavaString(pwd));
            }
        }
    }

    private void reportNotification(MemorySegment terminal, MemorySegment userdata, MemorySegment notification) {
        var value = notification.reinterpret(GhosttyTerminalDesktopNotification.sizeof());
        this.notification.accept(new Notification(
                toJavaString(GhosttyTerminalDesktopNotification.title(value)),
                toJavaString(GhosttyTerminalDesktopNotification.body(value))));
    }

    private void reportProgress(MemorySegment terminal, MemorySegment userdata, MemorySegment report) {
        try {
            var value = report.reinterpret(GhosttyTerminalProgressReport.sizeof());
            var nativeState = GhosttyTerminalProgressReport.state(value);
            Progress progress;
            if (nativeState == ghostty_vt_h.GHOSTTY_TERMINAL_PROGRESS_STATE_REMOVE()) {
                progress = null;
            } else {
                Progress.State state;
                if (nativeState == ghostty_vt_h.GHOSTTY_TERMINAL_PROGRESS_STATE_SET()
                        || nativeState == ghostty_vt_h.GHOSTTY_TERMINAL_PROGRESS_STATE_INDETERMINATE()) {
                    state = Progress.State.ACTIVE;
                } else if (nativeState == ghostty_vt_h.GHOSTTY_TERMINAL_PROGRESS_STATE_PAUSE()) {
                    state = Progress.State.PAUSED;
                } else if (nativeState == ghostty_vt_h.GHOSTTY_TERMINAL_PROGRESS_STATE_ERROR()) {
                    state = Progress.State.FAILED;
                } else {
                    return;
                }
                var percentage = GhosttyTerminalProgressReport.progress(value);
                if (nativeState == ghostty_vt_h.GHOSTTY_TERMINAL_PROGRESS_STATE_PAUSE()
                        && percentage == -1
                        && currentProgress instanceof Progress.Determinate current) {
                    progress = new Progress.Determinate(Progress.State.PAUSED, current.percentage());
                } else if (nativeState == ghostty_vt_h.GHOSTTY_TERMINAL_PROGRESS_STATE_INDETERMINATE()
                        || percentage == -1) {
                    progress = new Progress.Indeterminate(state);
                } else if (percentage >= 0 && percentage <= 100) {
                    progress = new Progress.Determinate(state, percentage);
                } else {
                    return;
                }
            }
            currentProgress = progress;
            this.progress.accept(progress);
        } catch (Throwable _) {
            // Exceptions must not escape an FFM upcall.
        }
    }

    private void reportShellState(MemorySegment terminal, MemorySegment userdata, MemorySegment event) {
        try {
            var value = event.reinterpret(GhosttyTerminalSemanticPrompt.sizeof());
            var kind = GhosttyTerminalSemanticPrompt.kind(value);
            if (kind == ghostty_vt_h.GHOSTTY_SEMANTIC_PROMPT_PROMPT_START()) {
                var promptKind = PROMPT_KINDS.get(GhosttyTerminalSemanticPrompt.prompt_kind(value));
                if (promptKind == null) {
                    return;
                }
                shellStateChanged.accept(new ShellState.Prompt(promptKind));
            } else if (kind == ghostty_vt_h.GHOSTTY_SEMANTIC_PROMPT_INPUT_START()) {
                shellStateChanged.accept(new ShellState.InputReady());
            } else if (kind == ghostty_vt_h.GHOSTTY_SEMANTIC_PROMPT_OUTPUT_START()) {
                shellStateChanged.accept(new ShellState.Running(toJavaString(GhosttyTerminalSemanticPrompt.command(value))));
            } else if (kind == ghostty_vt_h.GHOSTTY_SEMANTIC_PROMPT_COMMAND_END()) {
                shellStateChanged.accept(new ShellState.Finished(
                        GhosttyTerminalSemanticPrompt.has_exit_code(value) ? GhosttyTerminalSemanticPrompt.exit_code(value) : null,
                        toJavaString(GhosttyTerminalSemanticPrompt.error(value))));
            }
        } catch (Throwable _) {
            // Exceptions must not escape an FFM upcall.
        }
    }

    private static String toJavaString(MemorySegment value) {
        var length = GhosttyString.len(value);
        if (length == 0) {
            return "";
        }
        var pointer = GhosttyString.ptr(value);
        if (pointer.equals(MemorySegment.NULL)) {
            return "";
        }
        return new String(pointer.reinterpret(length).toArray(ValueLayout.JAVA_BYTE), StandardCharsets.UTF_8);
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }

        try (callbackArena) {
            ghostty_vt_h.ghostty_formatter_free(selectionFormatter);
            ghostty_vt_h.ghostty_selection_gesture_free(selectionGesture, terminal);
            ghostty_vt_h.ghostty_mouse_event_free(mouseEvent);
            ghostty_vt_h.ghostty_mouse_encoder_free(mouseEncoder);
            ghostty_vt_h.ghostty_key_event_free(keyEvent);
            ghostty_vt_h.ghostty_key_encoder_free(keyEncoder);
            ghostty_vt_h.ghostty_render_state_row_cells_free(linkRowCells);
            ghostty_vt_h.ghostty_render_state_row_iterator_free(linkRowIterator);
            ghostty_vt_h.ghostty_render_state_row_cells_free(rowCells);
            ghostty_vt_h.ghostty_render_state_row_iterator_free(rowIterator);
            ghostty_vt_h.ghostty_render_state_image_iterator_free(imageIterator);
            ghostty_vt_h.ghostty_render_state_free(renderState);
            ghostty_vt_h.ghostty_search_free(search);
            ghostty_vt_h.ghostty_terminal_free(terminal);
            kittyImageCache = Map.of();
            placements = List.of();
        }
    }

    Size resize(
            double widthPx,
            double heightPx,
            TerminalView.FontMetrics metrics,
            double scrollbarReservedWidthPx,
            double scaleX,
            double scaleY) {
        if (widthPx <= 0 || heightPx <= 0) {
            return null;
        }

        var cellWidthPx = Math.clamp((int) Math.round(metrics.cellWidthPx() * scaleX), 1, MAX_GHOSTTY_DIMENSION);
        var cellHeightPx = Math.clamp((int) Math.round(metrics.cellHeightPx() * scaleY), 1, MAX_GHOSTTY_DIMENSION);
        var columns = Math.clamp(
                (int) Math.floor(Math.max(0, widthPx - scrollbarReservedWidthPx) / metrics.cellWidthPx()),
                1,
                MAX_GHOSTTY_DIMENSION / cellWidthPx);
        var rows = Math.clamp(
                (int) Math.floor(heightPx / metrics.cellHeightPx()),
                1,
                MAX_GHOSTTY_DIMENSION / cellHeightPx);
        clearLinkCache();
        requireGhosttySuccess(
                ghostty_vt_h.ghostty_terminal_resize(
                        terminal,
                        (short) columns,
                        (short) rows,
                        cellWidthPx,
                        cellHeightPx),
                "ghostty_terminal_resize");
        scrollOffsetRows = 0;
        size = new Size(columns, rows, columns * cellWidthPx, rows * cellHeightPx);
        physicalCellWidthPx = cellWidthPx;
        physicalCellHeightPx = cellHeightPx;
        updateRenderState();
        return size;
    }

    void writeToTerminal(byte[] bytes) {
        try (var arena = Arena.ofConfined()) {
            var nativeBytes = arena.allocateFrom(ValueLayout.JAVA_BYTE, bytes);
            try {
                ghostty_vt_h.ghostty_terminal_vt_write(terminal, nativeBytes, bytes.length);
            } finally {
                clearLinkCache();
            }
        }
        updateRenderState();
    }

    byte[] encodeFocus(boolean focused) {
        try (var arena = Arena.ofConfined()) {
            var buffer = arena.allocate(8);
            var written = arena.allocate(ValueLayout.JAVA_LONG);
            requireGhosttySuccess(
                    ghostty_vt_h.ghostty_focus_encode(
                            focused ? ghostty_vt_h.GHOSTTY_FOCUS_GAINED() : ghostty_vt_h.GHOSTTY_FOCUS_LOST(),
                            buffer,
                            buffer.byteSize(),
                            written),
                    "ghostty_focus_encode");
            var length = Math.toIntExact(written.get(ValueLayout.JAVA_LONG, 0));
            return length == 0
                    ? new byte[0]
                    : buffer.asSlice(0, length).toArray(ValueLayout.JAVA_BYTE);
        }
    }

    void scrollViewportBy(long deltaRows) {
        scrollOffsetRows = 0;
        if (deltaRows == 0) {
            return;
        }

        try (var arena = Arena.ofConfined()) {
            var behavior = GhosttyTerminalScrollViewport.allocate(arena);
            GhosttyTerminalScrollViewport.tag(behavior, ghostty_vt_h.GHOSTTY_TERMINAL_SCROLL_VIEWPORT_DELTA());
            GhosttyTerminalScrollViewportValue.delta(GhosttyTerminalScrollViewport.value(behavior), deltaRows);
            requireGhosttySuccess(ghostty_vt_h.ghostty_terminal_scroll_viewport(terminal, behavior), "ghostty_terminal_scroll_viewport");
        }
        updateRenderState();
    }

    void scrollViewportTo(long row) {
        scrollOffsetRows = 0;
        try (var arena = Arena.ofConfined()) {
            var behavior = GhosttyTerminalScrollViewport.allocate(arena);
            GhosttyTerminalScrollViewport.tag(behavior, ghostty_vt_h.GHOSTTY_TERMINAL_SCROLL_VIEWPORT_ROW());
            GhosttyTerminalScrollViewportValue.row(GhosttyTerminalScrollViewport.value(behavior), row);
            requireGhosttySuccess(ghostty_vt_h.ghostty_terminal_scroll_viewport(terminal, behavior), "ghostty_terminal_scroll_viewport");
        }
        updateRenderState();
    }

    void scrollViewportToBottom() {
        scrollOffsetRows = 0;
        try (var arena = Arena.ofConfined()) {
            var behavior = GhosttyTerminalScrollViewport.allocate(arena);
            GhosttyTerminalScrollViewport.tag(behavior, ghostty_vt_h.GHOSTTY_TERMINAL_SCROLL_VIEWPORT_BOTTOM());
            requireGhosttySuccess(ghostty_vt_h.ghostty_terminal_scroll_viewport(terminal, behavior), "ghostty_terminal_scroll_viewport");
        }
        updateRenderState();
    }

    boolean mouseShiftCapture() {
        try (var arena = Arena.ofConfined()) {
            var capture = arena.allocate(ValueLayout.JAVA_BOOLEAN);
            var result = ghostty_vt_h.ghostty_terminal_get(
                    terminal, ghostty_vt_h.GHOSTTY_TERMINAL_DATA_MOUSE_SHIFT_CAPTURE(), capture);
            if (result == ghostty_vt_h.GHOSTTY_NO_VALUE()) {
                return false;
            }
            requireGhosttySuccess(result, "ghostty_terminal_get(mouse_shift_capture)");
            return capture.get(ValueLayout.JAVA_BOOLEAN, 0);
        }
    }

    boolean mouseTrackingEnabled() {
        try (var arena = Arena.ofConfined()) {
            var mouseTracking = arena.allocate(ValueLayout.JAVA_BOOLEAN);
            return ghostty_vt_h.ghostty_terminal_get(
                    terminal,
                    ghostty_vt_h.GHOSTTY_TERMINAL_DATA_MOUSE_TRACKING(),
                    mouseTracking) == GHOSTTY_SUCCESS && mouseTracking.get(ValueLayout.JAVA_BOOLEAN, 0);
        }
    }

    Cursor mouseCursor() {
        try (var arena = Arena.ofConfined()) {
            var shape = arena.allocate(ValueLayout.JAVA_INT);
            requireGhosttySuccess(
                    ghostty_vt_h.ghostty_terminal_get(terminal, ghostty_vt_h.GHOSTTY_TERMINAL_DATA_MOUSE_SHAPE(), shape),
                    "ghostty_terminal_get(mouse_shape)");
            return MOUSE_CURSORS.getOrDefault(shape.get(ValueLayout.JAVA_INT, 0), Cursor.TEXT);
        }
    }

    void scrollViewportSmoothlyBy(double deltaRows) {
        if (!Double.isFinite(deltaRows) || deltaRows == 0) {
            return;
        }
        try (var arena = Arena.ofConfined()) {
            var scrollbar = GhosttyTerminalScrollbar.allocate(arena);
            requireGhosttySuccess(
                    ghostty_vt_h.ghostty_terminal_get(terminal, ghostty_vt_h.GHOSTTY_TERMINAL_DATA_SCROLLBAR(), scrollbar),
                    "ghostty_terminal_get(scrollbar)");
            var offset = GhosttyTerminalScrollbar.offset(scrollbar);
            var target = Math.clamp(offset + scrollOffsetRows + deltaRows,
                    0.0, Math.max(0, GhosttyTerminalScrollbar.total(scrollbar) - GhosttyTerminalScrollbar.len(scrollbar)));
            var row = (long) Math.floor(target);
            scrollOffsetRows = target - row;
            if (row != offset) {
                var behavior = GhosttyTerminalScrollViewport.allocate(arena);
                GhosttyTerminalScrollViewport.tag(behavior, ghostty_vt_h.GHOSTTY_TERMINAL_SCROLL_VIEWPORT_ROW());
                GhosttyTerminalScrollViewportValue.row(GhosttyTerminalScrollViewport.value(behavior), row);
                requireGhosttySuccess(ghostty_vt_h.ghostty_terminal_scroll_viewport(terminal, behavior), "ghostty_terminal_scroll_viewport");
            }
        }
        updateRenderState();
    }

    boolean alternateScreenActive() {
        try (var arena = Arena.ofConfined()) {
            var activeScreen = arena.allocate(ValueLayout.JAVA_INT);
            return ghostty_vt_h.ghostty_terminal_get(
                    terminal,
                    ghostty_vt_h.GHOSTTY_TERMINAL_DATA_ACTIVE_SCREEN(),
                    activeScreen) == GHOSTTY_SUCCESS
                    && activeScreen.get(ValueLayout.JAVA_INT, 0) == ghostty_vt_h.GHOSTTY_TERMINAL_SCREEN_ALTERNATE();
        }
    }

    byte[] encodeMousePress(
            MouseButton button,
            double x,
            double y,
            short mods,
            double widthPx,
            double heightPx,
            TerminalView.FontMetrics metrics,
            double scrollbarReservedWidthPx,
            boolean anyButtonPressed) {
        refreshMouseEncoder(anyButtonPressed, widthPx, heightPx, metrics, scrollbarReservedWidthPx);
        return encodeMouseButton(ghostty_vt_h.GHOSTTY_MOUSE_ACTION_PRESS(), button.ghosttyButton(), x, y + scrollOffsetRows * metrics.cellHeightPx(), mods);
    }

    byte[] encodeMouseRelease(
            MouseButton button,
            double x,
            double y,
            short mods,
            double widthPx,
            double heightPx,
            TerminalView.FontMetrics metrics,
            double scrollbarReservedWidthPx,
            boolean anyButtonPressed) {
        refreshMouseEncoder(anyButtonPressed, widthPx, heightPx, metrics, scrollbarReservedWidthPx);
        return encodeMouseButton(ghostty_vt_h.GHOSTTY_MOUSE_ACTION_RELEASE(), button.ghosttyButton(), x, y + scrollOffsetRows * metrics.cellHeightPx(), mods);
    }

    byte[] encodeMouseMotion(
            MouseButton button,
            double x,
            double y,
            short mods,
            double widthPx,
            double heightPx,
            TerminalView.FontMetrics metrics,
            double scrollbarReservedWidthPx,
            boolean anyButtonPressed) {
        refreshMouseEncoder(anyButtonPressed, widthPx, heightPx, metrics, scrollbarReservedWidthPx);
        return encodeMouseButton(ghostty_vt_h.GHOSTTY_MOUSE_ACTION_MOTION(), button.ghosttyButton(), x, y + scrollOffsetRows * metrics.cellHeightPx(), mods);
    }

    byte[] encodeMouseScroll(
            double x,
            double y,
            int lineDelta,
            short mods,
            double widthPx,
            double heightPx,
            TerminalView.FontMetrics metrics,
            double scrollbarReservedWidthPx) {
        var button = lineDelta > 0
                ? ghostty_vt_h.GHOSTTY_MOUSE_BUTTON_FOUR()
                : ghostty_vt_h.GHOSTTY_MOUSE_BUTTON_FIVE();
        var count = Math.abs(lineDelta);
        var chunks = new byte[count * 2][];
        var chunkCount = 0;
        var totalLength = 0;
        refreshMouseEncoder(false, widthPx, heightPx, metrics, scrollbarReservedWidthPx);
        var mouseY = y + scrollOffsetRows * metrics.cellHeightPx();
        for (var i = 0; i < count; i++) {
            var press = encodeMouseButton(
                    ghostty_vt_h.GHOSTTY_MOUSE_ACTION_PRESS(),
                    button,
                    x,
                    mouseY,
                    mods);
            if (press.length > 0) {
                chunks[chunkCount++] = press;
                totalLength += press.length;
            }

            var release = encodeMouseButton(
                    ghostty_vt_h.GHOSTTY_MOUSE_ACTION_RELEASE(),
                    button,
                    x,
                    mouseY,
                    mods);
            if (release.length > 0) {
                chunks[chunkCount++] = release;
                totalLength += release.length;
            }
        }
        if (totalLength == 0) {
            return new byte[0];
        }

        var bytes = new byte[totalLength];
        var offset = 0;
        for (var i = 0; i < chunkCount; i++) {
            var chunk = chunks[i];
            System.arraycopy(chunk, 0, bytes, offset, chunk.length);
            offset += chunk.length;
        }
        return bytes;
    }

    int viewportRowCount(int fallback, int cellHeightPx, double heightPx) {
        try (var arena = Arena.ofConfined()) {
            var rows = arena.allocate(ValueLayout.JAVA_SHORT);
            if (ghostty_vt_h.ghostty_terminal_get(
                    terminal,
                    ghostty_vt_h.GHOSTTY_TERMINAL_DATA_ROWS(),
                    rows) != GHOSTTY_SUCCESS) {
                return Math.max(1, fallback > 0 ? fallback : (int) Math.floor(heightPx / cellHeightPx));
            }
            return Math.max(1, Short.toUnsignedInt(rows.get(ValueLayout.JAVA_SHORT, 0)));
        }
    }

    ScrollbarInfo scrollbarInfo(double widthPx, double heightPx, double scrollbarReservedWidthPx, double minScrollbarHeightPx) {
        try (var arena = Arena.ofConfined()) {
            var scrollbar = GhosttyTerminalScrollbar.allocate(arena);
            if (ghostty_vt_h.ghostty_terminal_get(
                    terminal,
                    ghostty_vt_h.GHOSTTY_TERMINAL_DATA_SCROLLBAR(),
                    scrollbar) != GHOSTTY_SUCCESS) {
                return null;
            }

            var total = GhosttyTerminalScrollbar.total(scrollbar);
            var visible = GhosttyTerminalScrollbar.len(scrollbar);
            if (visible <= 0) {
                return null;
            }

            var scrollableRows = Math.max(0, total - visible);
            var thumbHeight = scrollableRows == 0
                    ? 0
                    : Math.max(minScrollbarHeightPx, heightPx * ((double) visible / total));
            var thumbY = scrollableRows == 0
                    ? 0
                    : (heightPx - thumbHeight) * ((GhosttyTerminalScrollbar.offset(scrollbar) + scrollOffsetRows) / scrollableRows);
            return new ScrollbarInfo(
                    total,
                    visible,
                    GhosttyTerminalScrollbar.offset(scrollbar),
                    Math.max(0, widthPx - scrollbarReservedWidthPx),
                    Math.max(0, heightPx),
                    thumbY,
                    thumbHeight);
        }
    }

    int promptRowBefore(long row) {
        var rows = totalRowCount();
        if (rows <= 0 || row <= 0) {
            return -1;
        }

        try (var arena = Arena.ofConfined()) {
            for (var currentRow = Math.toIntExact(Math.min(row - 1, rows - 1L)); currentRow >= 0; currentRow--) {
                if (rowSemanticPrompt(currentRow, arena) == ghostty_vt_h.GHOSTTY_ROW_SEMANTIC_PROMPT()) {
                    return currentRow;
                }
            }
            return -1;
        }
    }

    int promptRowAfter(long row) {
        var rows = totalRowCount();
        if (rows <= 0 || row >= rows - 1L) {
            return -1;
        }

        try (var arena = Arena.ofConfined()) {
            for (var currentRow = Math.toIntExact(Math.max(0, row + 1)); currentRow < rows; currentRow++) {
                if (rowSemanticPrompt(currentRow, arena) == ghostty_vt_h.GHOSTTY_ROW_SEMANTIC_PROMPT()) {
                    return currentRow;
                }
            }
            return -1;
        }
    }

    boolean isPromptRow(long row) {
        var rows = totalRowCount();
        if (row < 0 || row >= rows) {
            return false;
        }

        try (var arena = Arena.ofConfined()) {
            return rowSemanticPrompt(Math.toIntExact(row), arena) == ghostty_vt_h.GHOSTTY_ROW_SEMANTIC_PROMPT();
        }
    }

    boolean hasSelection() {
        try (var arena = Arena.ofConfined()) {
            return !activeSelection(arena).equals(MemorySegment.NULL);
        }
    }

    boolean clearSelection() {
        if (!hasSelection()) {
            return false;
        }

        setActiveSelection(MemorySegment.NULL);
        updateRenderState();
        return true;
    }

    boolean selectAll() {
        try (var arena = Arena.ofConfined()) {
            var selection = GhosttySelection.allocate(arena);
            var result = ghostty_vt_h.ghostty_terminal_select_all(terminal, selection);
            if (result == ghostty_vt_h.GHOSTTY_NO_VALUE()) {
                setActiveSelection(MemorySegment.NULL);
                updateRenderState();
                return false;
            }

            requireGhosttySuccess(result, "ghostty_terminal_select_all");
            setActiveSelection(selection);
        }
        updateRenderState();
        return true;
    }

    boolean adjustSelection(int adjustment) {
        try (var arena = Arena.ofConfined()) {
            var selection = activeSelection(arena);
            if (selection.equals(MemorySegment.NULL)) {
                return false;
            }

            requireGhosttySuccess(
                    ghostty_vt_h.ghostty_terminal_selection_adjust(terminal, selection, adjustment),
                    "ghostty_terminal_selection_adjust");
            setActiveSelection(selection);
        }
        updateRenderState();
        return true;
    }

    Selection.ScreenPoint selectionFocus() {
        try (var arena = Arena.ofConfined()) {
            var selection = activeSelection(arena);
            if (selection.equals(MemorySegment.NULL)) {
                return null;
            }

            return screenPoint(GhosttySelection.end(selection), arena);
        }
    }

    String selectedText() {
        try (var arena = Arena.ofConfined()) {
            var selection = activeSelection(arena);
            if (selection.equals(MemorySegment.NULL)) {
                return "";
            }

            requireGhosttySuccess(
                    ghostty_vt_h.ghostty_formatter_set(selectionFormatter, ghostty_vt_h.GHOSTTY_FORMATTER_OPT_SELECTION(), selection),
                    "ghostty_formatter_set(selection)");
            var outputPointer = arena.allocate(ValueLayout.ADDRESS);
            var outputLength = arena.allocate(ValueLayout.JAVA_LONG);
            requireGhosttySuccess(
                    ghostty_vt_h.ghostty_formatter_format_alloc(selectionFormatter, MemorySegment.NULL, outputPointer, outputLength),
                    "ghostty_formatter_format_alloc");
            var length = outputLength.get(ValueLayout.JAVA_LONG, 0);
            if (length == 0) {
                return "";
            }
            var output = outputPointer.get(ValueLayout.ADDRESS, 0);
            try {
                return new String(output.reinterpret(length).toArray(ValueLayout.JAVA_BYTE), StandardCharsets.UTF_8);
            } finally {
                ghostty_vt_h.ghostty_free(MemorySegment.NULL, output, length);
            }
        }
    }

    boolean canExtendSelection() {
        // Leave rapid clicks to Ghostty's word and line selection gestures.
        return System.nanoTime() - lastSelectionPressNanos > SELECTION_REPEAT_INTERVAL_NS
                && selectionGestureClickCount() > 0 && hasSelection();
    }

    boolean selectionGesturePress(
            CellHit hit,
            double x,
            double y,
            TerminalView.FontMetrics metrics) {
        try (var arena = Arena.ofConfined()) {
            var event = selectionGestureEvent(arena, ghostty_vt_h.GHOSTTY_SELECTION_GESTURE_EVENT_TYPE_PRESS());
            try {
                var ref = gridRef(hit.screenPoint(), arena);
                if (ref == null) {
                    return false;
                }

                setSelectionGestureRef(event, ref);
                setSelectionGesturePosition(event, arena, x, y);
                setSelectionGestureDouble(event, arena, ghostty_vt_h.GHOSTTY_SELECTION_GESTURE_EVENT_OPT_REPEAT_DISTANCE(), metrics.cellWidthPx());
                lastSelectionPressNanos = System.nanoTime();
                setSelectionGestureLong(event, arena, ghostty_vt_h.GHOSTTY_SELECTION_GESTURE_EVENT_OPT_TIME_NS(), lastSelectionPressNanos);
                setSelectionGestureLong(event, arena, ghostty_vt_h.GHOSTTY_SELECTION_GESTURE_EVENT_OPT_REPEAT_INTERVAL_NS(), SELECTION_REPEAT_INTERVAL_NS);
                return applySelectionGestureEvent(arena, event, true);
            } finally {
                ghostty_vt_h.ghostty_selection_gesture_event_free(event);
            }
        }
    }

    boolean selectionGestureDrag(
            CellHit hit,
            double x,
            double y,
            boolean rectangle,
            TerminalView.FontMetrics metrics,
            double heightPx) {
        try (var arena = Arena.ofConfined()) {
            var event = selectionGestureEvent(arena, ghostty_vt_h.GHOSTTY_SELECTION_GESTURE_EVENT_TYPE_DRAG());
            try {
                var ref = gridRef(hit.screenPoint(), arena);
                if (ref == null) {
                    return false;
                }

                setSelectionGestureRef(event, ref);
                setSelectionGesturePosition(event, arena, x, y);
                setSelectionGestureBoolean(event, arena, ghostty_vt_h.GHOSTTY_SELECTION_GESTURE_EVENT_OPT_RECTANGLE(), rectangle);
                setSelectionGestureGeometry(event, arena, metrics, heightPx);
                return applySelectionGestureEvent(arena, event, false);
            } finally {
                ghostty_vt_h.ghostty_selection_gesture_event_free(event);
            }
        }
    }

    boolean selectionGestureAutoscrollTick(
            CellHit hit,
            double x,
            double y,
            boolean rectangle,
            TerminalView.FontMetrics metrics,
            double heightPx) {
        try (var arena = Arena.ofConfined()) {
            var event = selectionGestureEvent(arena, ghostty_vt_h.GHOSTTY_SELECTION_GESTURE_EVENT_TYPE_AUTOSCROLL_TICK());
            try {
                var viewportY = hit.viewportY();
                var scrollbar = GhosttyTerminalScrollbar.allocate(arena);
                requireGhosttySuccess(
                        ghostty_vt_h.ghostty_terminal_get(terminal, ghostty_vt_h.GHOSTTY_TERMINAL_DATA_SCROLLBAR(), scrollbar),
                        "ghostty_terminal_get(scrollbar)");
                var direction = selectionGestureAutoscroll();
                var offset = GhosttyTerminalScrollbar.offset(scrollbar);
                var bottom = GhosttyTerminalScrollbar.total(scrollbar) - GhosttyTerminalScrollbar.len(scrollbar);
                if (scrollOffsetRows != 0) {
                    if ((direction == SelectionAutoscroll.UP && offset == 0)
                            || (direction == SelectionAutoscroll.DOWN && offset + 1 >= bottom)) {
                        // The native tick scrolls before resolving the endpoint. At a boundary the grid snaps to whole rows.
                        scrollOffsetRows = 0;
                        viewportY = Math.min(viewportY, size.rows() - 1);
                    }
                }
                // A downward tick removes one available row before resolving the endpoint.
                var nextOffset = direction == SelectionAutoscroll.DOWN ? Math.min(offset + 1, bottom) : offset;
                viewportY = Math.min(viewportY, Math.toIntExact(GhosttyTerminalScrollbar.total(scrollbar) - nextOffset - 1));
                var viewport = GhosttyPointCoordinate.allocate(arena);
                GhosttyPointCoordinate.x(viewport, (short) hit.viewportX());
                GhosttyPointCoordinate.y(viewport, viewportY);
                requireGhosttySuccess(
                        ghostty_vt_h.ghostty_selection_gesture_event_set(
                                event,
                                ghostty_vt_h.GHOSTTY_SELECTION_GESTURE_EVENT_OPT_VIEWPORT(),
                                viewport),
                        "ghostty_selection_gesture_event_set(viewport)");
                setSelectionGesturePosition(event, arena, x, y);
                setSelectionGestureBoolean(event, arena, ghostty_vt_h.GHOSTTY_SELECTION_GESTURE_EVENT_OPT_RECTANGLE(), rectangle);
                setSelectionGestureGeometry(event, arena, metrics, heightPx);
                return applySelectionGestureEvent(arena, event, false);
            } finally {
                ghostty_vt_h.ghostty_selection_gesture_event_free(event);
            }
        }
    }

    void selectionGestureRelease(CellHit hit) {
        try (var arena = Arena.ofConfined()) {
            var event = selectionGestureEvent(arena, ghostty_vt_h.GHOSTTY_SELECTION_GESTURE_EVENT_TYPE_RELEASE());
            try {
                if (hit != null) {
                    var ref = gridRef(hit.screenPoint(), arena);
                    if (ref != null) {
                        setSelectionGestureRef(event, ref);
                    }
                }
                applySelectionGestureEvent(arena, event, false);
            } finally {
                ghostty_vt_h.ghostty_selection_gesture_event_free(event);
            }
        }
    }

    void resetSelectionGesture() {
        ghostty_vt_h.ghostty_selection_gesture_reset(selectionGesture, terminal);
    }

    boolean selectionGestureDragged() {
        try (var arena = Arena.ofConfined()) {
            var dragged = arena.allocate(ValueLayout.JAVA_BOOLEAN);
            requireGhosttySuccess(
                    ghostty_vt_h.ghostty_selection_gesture_get(
                            selectionGesture,
                            terminal,
                            ghostty_vt_h.GHOSTTY_SELECTION_GESTURE_DATA_DRAGGED(),
                            dragged),
                    "ghostty_selection_gesture_get(dragged)");
            return dragged.get(ValueLayout.JAVA_BOOLEAN, 0);
        }
    }

    int selectionGestureClickCount() {
        try (var arena = Arena.ofConfined()) {
            var clickCount = arena.allocate(ValueLayout.JAVA_BYTE);
            requireGhosttySuccess(
                    ghostty_vt_h.ghostty_selection_gesture_get(
                            selectionGesture,
                            terminal,
                            ghostty_vt_h.GHOSTTY_SELECTION_GESTURE_DATA_CLICK_COUNT(),
                            clickCount),
                    "ghostty_selection_gesture_get(click_count)");
            return Byte.toUnsignedInt(clickCount.get(ValueLayout.JAVA_BYTE, 0));
        }
    }

    SelectionAutoscroll selectionGestureAutoscroll() {
        try (var arena = Arena.ofConfined()) {
            var autoscroll = arena.allocate(ValueLayout.JAVA_INT);
            requireGhosttySuccess(
                    ghostty_vt_h.ghostty_selection_gesture_get(
                            selectionGesture,
                            terminal,
                            ghostty_vt_h.GHOSTTY_SELECTION_GESTURE_DATA_AUTOSCROLL(),
                            autoscroll),
                    "ghostty_selection_gesture_get(autoscroll)");
            var value = autoscroll.get(ValueLayout.JAVA_INT, 0);
            if (value == ghostty_vt_h.GHOSTTY_SELECTION_GESTURE_AUTOSCROLL_UP()) {
                return SelectionAutoscroll.UP;
            }
            if (value == ghostty_vt_h.GHOSTTY_SELECTION_GESTURE_AUTOSCROLL_DOWN()) {
                return SelectionAutoscroll.DOWN;
            }
            return SelectionAutoscroll.NONE;
        }
    }

    private static MemorySegment utf8String(Arena arena, String text) {
        var value = GhosttyString.allocate(arena);
        if (!text.isEmpty()) {
            var bytes = text.getBytes(StandardCharsets.UTF_8);
            GhosttyString.ptr(value, arena.allocateFrom(ValueLayout.JAVA_BYTE, bytes));
            GhosttyString.len(value, bytes.length);
        }
        return value;
    }

    void setSearchNeedle(String query) {
        try (var arena = Arena.ofConfined()) {
            var needle = utf8String(arena, query);
            requireGhosttySuccess(ghostty_vt_h.ghostty_search_set(search, ghostty_vt_h.GHOSTTY_SEARCH_OPT_NEEDLE(), needle), "ghostty_search_set(needle)");
        }
    }

    void advanceSearch(long budgetNs) {
        try (var arena = Arena.ofConfined()) {
            var status = arena.allocate(ValueLayout.JAVA_INT);
            var start = System.nanoTime();
            do {
                requireGhosttySuccess(ghostty_vt_h.ghostty_search_tick(search, status), "ghostty_search_tick");
                var value = status.get(ValueLayout.JAVA_INT, 0);
                if (value == ghostty_vt_h.GHOSTTY_SEARCH_STATUS_COMPLETE()) {
                    break;
                }
                if (value == ghostty_vt_h.GHOSTTY_SEARCH_STATUS_FEED_REQUIRED()) {
                    requireGhosttySuccess(ghostty_vt_h.ghostty_search_feed(search), "ghostty_search_feed");
                }
            } while (System.nanoTime() - start < budgetNs);
        }
    }

    boolean selectSearchMatch(boolean next) {
        try (var arena = Arena.ofConfined()) {
            var scrollbar = GhosttyTerminalScrollbar.allocate(arena);
            requireGhosttySuccess(ghostty_vt_h.ghostty_terminal_get(terminal, ghostty_vt_h.GHOSTTY_TERMINAL_DATA_SCROLLBAR(), scrollbar), "ghostty_terminal_get(scrollbar)");
            var previousOffset = GhosttyTerminalScrollbar.offset(scrollbar);
            var result = next ? ghostty_vt_h.ghostty_search_select_next(search) : ghostty_vt_h.ghostty_search_select_prev(search);
            if (result == ghostty_vt_h.GHOSTTY_NO_VALUE()) {
                return false;
            }
            requireGhosttySuccess(result, next ? "ghostty_search_select_next" : "ghostty_search_select_prev");
            requireGhosttySuccess(ghostty_vt_h.ghostty_terminal_get(terminal, ghostty_vt_h.GHOSTTY_TERMINAL_DATA_SCROLLBAR(), scrollbar), "ghostty_terminal_get(scrollbar)");
            if (GhosttyTerminalScrollbar.offset(scrollbar) != previousOffset) {
                scrollOffsetRows = 0;
                updateRenderState();
            }
            return true;
        }
    }

    SearchSnapshot searchSnapshot() {
        requireGhosttySuccess(ghostty_vt_h.ghostty_search_feed(search), "ghostty_search_feed");
        try (var arena = Arena.ofConfined()) {
            var total = arena.allocate(ValueLayout.JAVA_LONG);
            requireGhosttySuccess(ghostty_vt_h.ghostty_search_get(search, ghostty_vt_h.GHOSTTY_SEARCH_DATA_TOTAL_MATCHES(), total), "ghostty_search_get(total_matches)");
            var index = arena.allocate(ValueLayout.JAVA_LONG);
            var selectedIndex = ghostty_vt_h.ghostty_search_get(search, ghostty_vt_h.GHOSTTY_SEARCH_DATA_SELECTED_INDEX(), index);
            if (selectedIndex != ghostty_vt_h.GHOSTTY_NO_VALUE()) {
                requireGhosttySuccess(selectedIndex, "ghostty_search_get(selected_index)");
            }
            var selected = selectedIndex == GHOSTTY_SUCCESS ? Math.toIntExact(index.get(ValueLayout.JAVA_LONG, 0)) : -1;
            var selectedMatch = Selection.empty();
            if (selected >= 0) {
                var match = GhosttySelection.allocate(arena);
                requireGhosttySuccess(ghostty_vt_h.ghostty_search_get(search, ghostty_vt_h.GHOSTTY_SEARCH_DATA_SELECTED_MATCH(), match), "ghostty_search_get(selected_match)");
                selectedMatch = searchSelection(match, arena);
            }
            var buffer = GhosttySelectionBuffer.allocate(arena);
            var capacityResult = ghostty_vt_h.ghostty_search_get(search, ghostty_vt_h.GHOSTTY_SEARCH_DATA_VIEWPORT_MATCHES(), buffer);
            if (capacityResult != ghostty_vt_h.GHOSTTY_OUT_OF_SPACE()) {
                requireGhosttySuccess(capacityResult, "ghostty_search_get(viewport_matches capacity)");
            }
            var capacity = GhosttySelectionBuffer.len(buffer);
            var storage = GhosttySelection.allocateArray(capacity, arena);
            GhosttySelectionBuffer.ptr(buffer, storage);
            GhosttySelectionBuffer.cap(buffer, capacity);
            requireGhosttySuccess(ghostty_vt_h.ghostty_search_get(search, ghostty_vt_h.GHOSTTY_SEARCH_DATA_VIEWPORT_MATCHES(), buffer), "ghostty_search_get(viewport_matches)");
            var matches = new ArrayList<Selection>();
            for (var i = 0; i < GhosttySelectionBuffer.len(buffer); i++) {
                var match = searchSelection(storage.asSlice(i * GhosttySelection.sizeof(), GhosttySelection.sizeof()), arena);
                if (!match.isEmpty()) {
                    matches.add(match);
                }
            }
            // Give the selected match priority where highlights overlap.
            var highlightedMatch = matches.indexOf(selectedMatch);
            if (highlightedMatch >= 0) {
                matches.remove(highlightedMatch);
                matches.addFirst(selectedMatch);
                highlightedMatch = 0;
            }
            var status = arena.allocate(ValueLayout.JAVA_INT);
            requireGhosttySuccess(ghostty_vt_h.ghostty_search_get(search, ghostty_vt_h.GHOSTTY_SEARCH_DATA_STATUS(), status), "ghostty_search_get(status)");
            return new SearchSnapshot(SearchResult.append(SearchResult.empty(), matches, columnCount()), highlightedMatch, selected,
                    Math.toIntExact(total.get(ValueLayout.JAVA_LONG, 0)), status.get(ValueLayout.JAVA_INT, 0) == ghostty_vt_h.GHOSTTY_SEARCH_STATUS_COMPLETE());
        }
    }

    private Selection searchSelection(MemorySegment match, Arena arena) {
        var from = screenPoint(GhosttySelection.start(match), arena);
        var to = screenPoint(GhosttySelection.end(match), arena);
        return from == null || to == null ? Selection.empty() : Selection.linear(from, to);
    }

    record SearchSnapshot(SearchResult result, int highlightedMatch, int selectedIndex, int totalMatches, boolean complete) {
        static SearchSnapshot empty() {
            return new SearchSnapshot(SearchResult.empty(), -1, -1, 0, true);
        }
    }

    MatchedLinkMatcher linkMatcherAt(Selection.ScreenPoint point, List<TerminalLinkMatcher> linkMatchers) {
        if (linkMatchers.isEmpty()) {
            return null;
        }

        // The window covers the viewport wherever the point is in it, so the links found are the underlined ones.
        var line = logicalLine(point.y() - size.rows(), point.y(), point.y() + size.rows());
        if (line.text().isEmpty()) {
            return null;
        }

        for (var i = 0; i < linkMatchers.size(); i++) {
            var linkMatcher = linkMatchers.get(i);
            var matcher = linkMatcher.pattern().matcher(line.text());
            while (matcher.find()) {
                var selection = line.selection(matcher.start(), matcher.end());
                if (!selection.isEmpty() && contains(selection, point)) {
                    return new MatchedLinkMatcher(i, linkMatcher, matcher.toMatchResult(), selection);
                }
            }
        }
        return null;
    }

    private List<Selection> linkMatcherSelections(
            List<TerminalLinkMatcher> linkMatchers,
            int startRow,
            int endRow,
            Arena arena) {
        if (linkMatchers.isEmpty()) {
            return List.of();
        }

        var rows = totalRowCount();
        if (rows <= 0) {
            return List.of();
        }

        startRow = Math.clamp(startRow, 0, rows - 1);
        endRow = Math.clamp(endRow, startRow, rows - 1);

        var selections = new ArrayList<Selection>();
        for (var line : renderStateLogicalLines(startRow, endRow, arena)) {
            if (line.text().isEmpty()) {
                continue;
            }

            for (var linkMatcher : linkMatchers) {
                var matcher = linkMatcher.pattern().matcher(line.text());
                while (matcher.find()) {
                    var selection = line.selection(matcher.start(), matcher.end());
                    if (!selection.isEmpty()) {
                        selections.add(selection);
                    }
                }
            }
        }
        return selections;
    }

    private List<LogicalLine> renderStateLogicalLines(int viewportTop, int endRow, Arena arena) {
        var rowCellsPointer = arena.allocate(ValueLayout.ADDRESS);
        rowCellsPointer.set(ValueLayout.ADDRESS, 0, linkRowCells);
        var rawRow = arena.allocate(ValueLayout.JAVA_LONG);
        var wrap = arena.allocate(ValueLayout.JAVA_BOOLEAN);
        var wrapContinuation = arena.allocate(ValueLayout.JAVA_BOOLEAN);
        var rawCell = arena.allocate(ValueLayout.JAVA_LONG);
        var wide = arena.allocate(ValueLayout.JAVA_INT);
        var graphemeBuffer = GhosttyBuffer.allocate(arena);
        var graphemeBytesCapacity = MAX_GRAPHEME_CODEPOINTS * 4;
        var graphemeBytes = arena.allocate(graphemeBytesCapacity);
        var pendingEmptyColumns = new int[Math.max(0, columnCount())];
        var lines = new ArrayList<LogicalLine>();
        var text = new StringBuilder();
        var points = new ArrayList<Selection.ScreenPoint>();
        var lineStartRow = viewportTop;
        var lineStartsOutsideViewport = false;
        var lineOpen = false;
        var viewportRow = 0;

        while (viewportTop + viewportRow <= endRow
                && ghostty_vt_h.ghostty_render_state_row_iterator_next(linkRowIterator)) {
            requireGhosttySuccess(
                    ghostty_vt_h.ghostty_render_state_row_get(
                            linkRowIterator,
                            ghostty_vt_h.GHOSTTY_RENDER_STATE_ROW_DATA_RAW(),
                            rawRow),
                    "ghostty_render_state_row_get(raw)");
            requireGhosttySuccess(
                    ghostty_vt_h.ghostty_row_get(
                            rawRow.get(ValueLayout.JAVA_LONG, 0),
                            ghostty_vt_h.GHOSTTY_ROW_DATA_WRAP(),
                            wrap),
                    "ghostty_row_get(wrap)");
            requireGhosttySuccess(
                    ghostty_vt_h.ghostty_row_get(
                            rawRow.get(ValueLayout.JAVA_LONG, 0),
                            ghostty_vt_h.GHOSTTY_ROW_DATA_WRAP_CONTINUATION(),
                            wrapContinuation),
                    "ghostty_row_get(wrap_continuation)");

            if (!lineOpen) {
                lineStartRow = viewportTop + viewportRow;
                lineStartsOutsideViewport = viewportRow == 0
                        && wrapContinuation.get(ValueLayout.JAVA_BOOLEAN, 0);
                lineOpen = true;
            }
            if (!lineStartsOutsideViewport) {
                requireGhosttySuccess(
                        ghostty_vt_h.ghostty_render_state_row_get(
                                linkRowIterator,
                                ghostty_vt_h.GHOSTTY_RENDER_STATE_ROW_DATA_CELLS(),
                                rowCellsPointer),
                        "ghostty_render_state_row_get(cells)");
                var pendingEmptyCount = 0;
                var column = 0;
                while (ghostty_vt_h.ghostty_render_state_row_cells_next(linkRowCells)) {
                    GhosttyBuffer.ptr(graphemeBuffer, graphemeBytes);
                    GhosttyBuffer.cap(graphemeBuffer, graphemeBytesCapacity);
                    GhosttyBuffer.len(graphemeBuffer, 0);
                    var graphemeResult = ghostty_vt_h.ghostty_render_state_row_cells_get(
                            linkRowCells,
                            ghostty_vt_h.GHOSTTY_RENDER_STATE_ROW_CELLS_DATA_GRAPHEMES_UTF8(),
                            graphemeBuffer);
                    if (graphemeResult == ghostty_vt_h.GHOSTTY_OUT_OF_SPACE()) {
                        graphemeBytesCapacity = Math.toIntExact(GhosttyBuffer.len(graphemeBuffer));
                        graphemeBytes = arena.allocate(graphemeBytesCapacity);
                        GhosttyBuffer.ptr(graphemeBuffer, graphemeBytes);
                        GhosttyBuffer.cap(graphemeBuffer, graphemeBytesCapacity);
                        GhosttyBuffer.len(graphemeBuffer, 0);
                        requireGhosttySuccess(
                                ghostty_vt_h.ghostty_render_state_row_cells_get(
                                        linkRowCells,
                                        ghostty_vt_h.GHOSTTY_RENDER_STATE_ROW_CELLS_DATA_GRAPHEMES_UTF8(),
                                        graphemeBuffer),
                                "ghostty_render_state_row_cells_get(graphemes_utf8)");
                    } else {
                        requireGhosttySuccess(graphemeResult, "ghostty_render_state_row_cells_get(graphemes_utf8)");
                    }

                    var graphemeByteLength = Math.toIntExact(GhosttyBuffer.len(graphemeBuffer));
                    if (graphemeByteLength == 0) {
                        requireGhosttySuccess(
                                ghostty_vt_h.ghostty_render_state_row_cells_get(
                                        linkRowCells,
                                        ghostty_vt_h.GHOSTTY_RENDER_STATE_ROW_CELLS_DATA_RAW(),
                                        rawCell),
                                "ghostty_render_state_row_cells_get(raw)");
                        requireGhosttySuccess(
                                ghostty_vt_h.ghostty_cell_get(
                                        rawCell.get(ValueLayout.JAVA_LONG, 0),
                                        ghostty_vt_h.GHOSTTY_CELL_DATA_WIDE(),
                                        wide),
                                "ghostty_cell_get(wide)");
                        if (wide.get(ValueLayout.JAVA_INT, 0) != ghostty_vt_h.GHOSTTY_CELL_WIDE_SPACER_TAIL()) {
                            pendingEmptyColumns[pendingEmptyCount++] = column;
                        }
                    } else {
                        var row = viewportTop + viewportRow;
                        for (var i = 0; i < pendingEmptyCount; i++) {
                            text.append(' ');
                            points.add(new Selection.ScreenPoint(pendingEmptyColumns[i], row));
                        }
                        pendingEmptyCount = 0;
                        var point = new Selection.ScreenPoint(column, row);
                        for (var offset = 0; offset < graphemeByteLength;) {
                            var firstByte = Byte.toUnsignedInt(graphemeBytes.get(ValueLayout.JAVA_BYTE, offset));
                            var byteCount = firstByte < 0x80 ? 1 : firstByte < 0xE0 ? 2 : firstByte < 0xF0 ? 3 : 4;
                            var codePoint = switch (byteCount) {
                                case 1 ->
                                    firstByte;
                                case 2 ->
                                    firstByte & 0x1F;
                                case 3 ->
                                    firstByte & 0x0F;
                                case 4 ->
                                    firstByte & 0x07;
                                default ->
                                    throw new AssertionError();
                            };
                            for (var i = 1; i < byteCount; i++) {
                                codePoint = codePoint << 6
                                        | Byte.toUnsignedInt(graphemeBytes.get(ValueLayout.JAVA_BYTE, offset + i)) & 0x3F;
                            }
                            var start = text.length();
                            text.appendCodePoint(Character.isValidCodePoint(codePoint) ? codePoint : 0xFFFD);
                            for (var i = start; i < text.length(); i++) {
                                points.add(point);
                            }
                            offset += byteCount;
                        }
                    }
                    column++;
                }
            }

            viewportRow++;
            if (!wrap.get(ValueLayout.JAVA_BOOLEAN, 0)) {
                lines.add(lineStartsOutsideViewport
                        ? logicalLine(lineStartRow, lineStartRow, viewportTop + viewportRow - 1)
                        : new LogicalLine(text.toString(), List.copyOf(points)));
                text = new StringBuilder();
                points = new ArrayList<>();
                lineOpen = false;
            }
        }
        if (lineOpen) {
            lines.add(logicalLine(lineStartRow, lineStartRow, viewportTop + viewportRow - 1));
        }
        return lines;
    }

    private SearchResult linkMatcherResult(
            List<TerminalLinkMatcher> linkMatchers,
            int viewportTop,
            int viewportBottom) {
        if (linkMatchers.isEmpty()) {
            clearLinkCache();
            return SearchResult.empty();
        }

        var result = cachedLinks;
        if (result != null
                && result.viewportTop() == viewportTop
                && result.viewportBottom() == viewportBottom) {
            return result.result();
        }
        return rebuildLinkMatcherResult(linkMatchers, viewportTop, viewportBottom);
    }

    private SearchResult rebuildLinkMatcherResult(
            List<TerminalLinkMatcher> linkMatchers,
            int viewportTop,
            int viewportBottom) {
        var columns = columnCount();
        var visibleSelections = new ArrayList<Selection>();
        try (var arena = Arena.ofConfined()) {
            var rowIteratorPointer = arena.allocate(ValueLayout.ADDRESS);
            rowIteratorPointer.set(ValueLayout.ADDRESS, 0, linkRowIterator);
            requireGhosttySuccess(
                    ghostty_vt_h.ghostty_render_state_get(
                            renderState,
                            ghostty_vt_h.GHOSTTY_RENDER_STATE_DATA_ROW_ITERATOR(),
                            rowIteratorPointer),
                    "ghostty_render_state_get(row_iterator)");
            for (var selection : linkMatcherSelections(linkMatchers, viewportTop, viewportBottom, arena)) {
                var normalized = selection.normalized();
                if (normalized.to().y() < viewportTop || normalized.from().y() > viewportBottom) {
                    continue;
                }
                var fromRow = Math.max(viewportTop, normalized.from().y());
                var toRow = Math.min(viewportBottom, normalized.to().y());
                visibleSelections.add(Selection.linear(
                        new Selection.ScreenPoint(
                                fromRow == normalized.from().y() ? normalized.from().x() : 0,
                                fromRow),
                        new Selection.ScreenPoint(
                                toRow == normalized.to().y() ? normalized.to().x() : Math.max(0, columns - 1),
                                toRow)));
            }
        }
        var result = new CachedLinks(
                viewportTop,
                viewportBottom,
                SearchResult.append(
                        SearchResult.empty(),
                        visibleSelections,
                        columns));
        cachedLinks = result;
        return result.result();
    }

    void clearLinkCache() {
        cachedLinks = null;
    }

    int columnCount() {
        try (var arena = Arena.ofConfined()) {
            var cols = arena.allocate(ValueLayout.JAVA_SHORT);
            if (ghostty_vt_h.ghostty_terminal_get(terminal, ghostty_vt_h.GHOSTTY_TERMINAL_DATA_COLS(), cols) != GHOSTTY_SUCCESS) {
                return 0;
            }
            return Short.toUnsignedInt(cols.get(ValueLayout.JAVA_SHORT, 0));
        }
    }

    int totalRowCount() {
        try (var arena = Arena.ofConfined()) {
            var rows = arena.allocate(ValueLayout.JAVA_LONG);
            if (ghostty_vt_h.ghostty_terminal_get(terminal, ghostty_vt_h.GHOSTTY_TERMINAL_DATA_TOTAL_ROWS(), rows) != GHOSTTY_SUCCESS) {
                return 0;
            }
            return Math.toIntExact(rows.get(ValueLayout.JAVA_LONG, 0));
        }
    }

    CellHit hitTest(
            double x,
            double y,
            double widthPx,
            double heightPx,
            TerminalView.FontMetrics metrics,
            double scrollbarReservedWidthPx) {
        return hitTest(x, y, widthPx, heightPx, metrics, scrollbarReservedWidthPx, false);
    }

    CellHit clampedHitTest(
            double x,
            double y,
            double widthPx,
            double heightPx,
            TerminalView.FontMetrics metrics,
            double scrollbarReservedWidthPx) {
        return hitTest(x, y, widthPx, heightPx, metrics, scrollbarReservedWidthPx, true);
    }

    private CellHit hitTest(
            double x,
            double y,
            double widthPx,
            double heightPx,
            TerminalView.FontMetrics metrics,
            double scrollbarReservedWidthPx,
            boolean clamp) {
        var contentWidth = Math.max(0, widthPx - scrollbarReservedWidthPx);
        if (contentWidth <= 0 || heightPx <= 0) {
            return null;
        }
        if (!clamp && (x < 0 || y < 0 || x >= contentWidth || y >= heightPx)) {
            return null;
        }

        var hitX = clamp ? Math.clamp(x, 0.0, Math.max(0.0, contentWidth - 1.0)) : x;
        var hitY = (clamp ? Math.clamp(y, 0.0, Math.max(0.0, heightPx - 1.0)) : y)
                + scrollOffsetRows * metrics.cellHeightPx();
        try (var arena = Arena.ofConfined()) {
            var point = GhosttyPoint.allocate(arena);
            GhosttyPoint.tag(point, ghostty_vt_h.GHOSTTY_POINT_TAG_VIEWPORT());
            var coordinate = GhosttyPointCoordinate.allocate(arena);
            GhosttyPointCoordinate.x(coordinate, (short) Math.clamp((int) Math.floor(hitX / metrics.cellWidthPx()), 0, Math.max(0, columnCount() - 1)));
            var viewportY = Math.max(0, (int) Math.floor(hitY / metrics.cellHeightPx()));
            if (clamp) {
                var scrollbar = GhosttyTerminalScrollbar.allocate(arena);
                requireGhosttySuccess(
                        ghostty_vt_h.ghostty_terminal_get(terminal, ghostty_vt_h.GHOSTTY_TERMINAL_DATA_SCROLLBAR(), scrollbar),
                        "ghostty_terminal_get(scrollbar)");
                viewportY = Math.min(viewportY, Math.toIntExact(GhosttyTerminalScrollbar.total(scrollbar) - GhosttyTerminalScrollbar.offset(scrollbar) - 1));
            }
            GhosttyPointCoordinate.y(coordinate, viewportY);
            GhosttyPointValue.coordinate(GhosttyPoint.value(point), coordinate);

            var gridRef = GhosttyGridRef.allocate(arena);
            if (ghostty_vt_h.ghostty_terminal_grid_ref(terminal, point, gridRef) != GHOSTTY_SUCCESS) {
                return null;
            }

            var screenCoordinate = GhosttyPointCoordinate.allocate(arena);
            if (ghostty_vt_h.ghostty_terminal_point_from_grid_ref(
                    terminal,
                    gridRef,
                    ghostty_vt_h.GHOSTTY_POINT_TAG_SCREEN(),
                    screenCoordinate) != GHOSTTY_SUCCESS) {
                return null;
            }

            var cell = arena.allocate(ValueLayout.JAVA_LONG);
            if (ghostty_vt_h.ghostty_grid_ref_cell(gridRef, cell) != GHOSTTY_SUCCESS) {
                return null;
            }

            var hasText = arena.allocate(ValueLayout.JAVA_BOOLEAN);
            requireGhosttySuccess(
                    ghostty_vt_h.ghostty_cell_get(cell.get(ValueLayout.JAVA_LONG, 0), ghostty_vt_h.GHOSTTY_CELL_DATA_HAS_TEXT(), hasText),
                    "ghostty_cell_get(has_text)");
            var hyperlinkUri = hyperlinkUri(gridRef, arena);
            return new CellHit(
                    new Selection.ScreenPoint(
                            Short.toUnsignedInt(GhosttyPointCoordinate.x(screenCoordinate)),
                            GhosttyPointCoordinate.y(screenCoordinate)),
                    Short.toUnsignedInt(GhosttyPointCoordinate.x(coordinate)),
                    GhosttyPointCoordinate.y(coordinate),
                    hitX % metrics.cellWidthPx(),
                    hasText.get(ValueLayout.JAVA_BOOLEAN, 0),
                    hyperlinkUri);
        }
    }

    /// Returns the logical line that contains `row`, limited to the rows from `fromRow` to `toRow` plus
    /// [#LINK_CONTEXT_CELLS] on each side: a logical line may be megabytes long, and is read on every redraw.
    private LogicalLine logicalLine(int fromRow, int row, int toRow) {
        var columns = columnCount();
        var rows = totalRowCount();
        if (columns <= 0 || rows <= 0 || row >= rows) {
            return LogicalLine.empty();
        }

        var contextRows = Math.ceilDiv(LINK_CONTEXT_CELLS, columns);
        var firstRow = Math.max(0, fromRow - contextRows);
        var lastRow = Math.min(rows - 1, toRow + contextRows);
        try (var arena = Arena.ofConfined()) {
            var startRow = row;
            while (startRow > firstRow && rowWrapContinuation(new Selection.ScreenPoint(0, startRow), arena)) {
                startRow--;
            }

            var endRow = row;
            while (endRow < lastRow && rowWrap(new Selection.ScreenPoint(columns - 1, endRow), arena)) {
                endRow++;
            }

            var text = new StringBuilder();
            var points = new ArrayList<Selection.ScreenPoint>();
            for (var lineRow = startRow; lineRow <= endRow; lineRow++) {
                appendLogicalLineRow(text, points, lineRow, columns, arena);
            }
            return new LogicalLine(text.toString(), List.copyOf(points));
        }
    }

    Selection hyperlinkSelection(Selection.ScreenPoint point, String uri) {
        if (uri.isEmpty()) {
            return Selection.empty();
        }

        var columns = columnCount();
        if (columns <= 0) {
            return Selection.empty();
        }

        try (var arena = Arena.ofConfined()) {
            if (!uri.equals(cellHyperlink(point, arena))) {
                return Selection.empty();
            }

            var start = point;
            while (true) {
                var previous = previous(start, columns);
                if (previous.equals(start) || !isSoftWrappedBoundary(previous, start, columns, arena) || !uri.equals(cellHyperlink(previous, arena))) {
                    break;
                }
                start = previous;
            }

            var end = point;
            while (true) {
                var next = next(end, columns);
                if (next.equals(end) || !isSoftWrappedBoundary(end, next, columns, arena) || !uri.equals(cellHyperlink(next, arena))) {
                    break;
                }
                end = next;
            }

            return Selection.linear(start, end);
        }
    }

    boolean readMode(short mode) {
        try (var arena = Arena.ofConfined()) {
            var config = GhosttyTerminalModeConfig.allocate(arena);
            GhosttyTerminalModeConfig.mode(config, mode);
            return ghostty_vt_h.ghostty_terminal_get(
                            terminal,
                            ghostty_vt_h.GHOSTTY_TERMINAL_DATA_MODE(),
                            config) == GHOSTTY_SUCCESS
                    && GhosttyTerminalModeConfig.value(config);
        }
    }

    byte[] encode(KeyInput.EncodeOutput output, boolean macOptionAsAlt) {
        refreshKeyEncoder(macOptionAsAlt);
        try (var arena = Arena.ofConfined()) {
            requireGhosttySuccess(ghostty_vt_h.ghostty_key_event_set_action(keyEvent, output.action()), "ghostty_key_event_set_action");
            requireGhosttySuccess(ghostty_vt_h.ghostty_key_event_set_key(keyEvent, output.ghosttyKey()), "ghostty_key_event_set_key");
            requireGhosttySuccess(ghostty_vt_h.ghostty_key_event_set_mods(keyEvent, output.mods()), "ghostty_key_event_set_mods");
            requireGhosttySuccess(ghostty_vt_h.ghostty_key_event_set_consumed_mods(keyEvent, output.consumedMods()), "ghostty_key_event_set_consumed_mods");
            requireGhosttySuccess(ghostty_vt_h.ghostty_key_event_set_unshifted_codepoint(keyEvent, output.unshiftedCodepoint()), "ghostty_key_event_set_unshifted_codepoint");
            requireGhosttySuccess(ghostty_vt_h.ghostty_key_event_set_composing(keyEvent, output.composing()), "ghostty_key_event_set_composing");

            var text = utf8String(arena, output.utf8());
            requireGhosttySuccess(ghostty_vt_h.ghostty_key_event_set_utf8(keyEvent, text), "ghostty_key_event_set_utf8");
            try {
                var written = arena.allocate(ValueLayout.JAVA_LONG);
                var buffer = arena.allocate(KEY_BUFFER_SIZE);
                var result = ghostty_vt_h.ghostty_key_encoder_encode(
                        keyEncoder,
                        keyEvent,
                        buffer,
                        buffer.byteSize(),
                        written);
                if (result == ghostty_vt_h.GHOSTTY_OUT_OF_SPACE()) {
                    var required = written.get(ValueLayout.JAVA_LONG, 0);
                    buffer = arena.allocate(required);
                    requireGhosttySuccess(
                            ghostty_vt_h.ghostty_key_encoder_encode(
                                    keyEncoder,
                                    keyEvent,
                                    buffer,
                                    buffer.byteSize(),
                                    written),
                            "ghostty_key_encoder_encode");
                } else {
                    requireGhosttySuccess(result, "ghostty_key_encoder_encode");
                }

                var length = Math.toIntExact(written.get(ValueLayout.JAVA_LONG, 0));
                if (length == 0) {
                    return new byte[0];
                }
                return buffer.asSlice(0, length).toArray(ValueLayout.JAVA_BYTE);
            } finally {
                // The reusable event borrows the text until it is replaced.
                if (!output.utf8().isEmpty()) {
                    GhosttyString.ptr(text, MemorySegment.NULL);
                    GhosttyString.len(text, 0);
                    requireGhosttySuccess(ghostty_vt_h.ghostty_key_event_set_utf8(keyEvent, text), "ghostty_key_event_set_utf8");
                }
            }
        }
    }

    byte[] encodePaste(String text, boolean bracketed) {
        var input = text.getBytes(StandardCharsets.UTF_8);
        try (var arena = Arena.ofConfined()) {
            var data = arena.allocateFrom(ValueLayout.JAVA_BYTE, input);
            var written = arena.allocate(ValueLayout.JAVA_LONG);
            var result = ghostty_vt_h.ghostty_paste_encode(
                    data,
                    input.length,
                    bracketed,
                    MemorySegment.NULL,
                    0,
                    written);
            if (result != GHOSTTY_SUCCESS && result != ghostty_vt_h.GHOSTTY_OUT_OF_SPACE()) {
                requireGhosttySuccess(result, "ghostty_paste_encode");
            }

            var buffer = arena.allocate(Math.max(1, written.get(ValueLayout.JAVA_LONG, 0)));
            requireGhosttySuccess(
                    ghostty_vt_h.ghostty_paste_encode(
                            data,
                            input.length,
                            bracketed,
                            buffer,
                            buffer.byteSize(),
                            written),
                    "ghostty_paste_encode");
            var length = Math.toIntExact(written.get(ValueLayout.JAVA_LONG, 0));
            return buffer.asSlice(0, length).toArray(ValueLayout.JAVA_BYTE);
        }
    }

    private MemorySegment kittyGraphics(Arena arena) {
        var pointer = arena.allocate(ValueLayout.ADDRESS);
        requireGhosttySuccess(
                ghostty_vt_h.ghostty_terminal_get(terminal, ghostty_vt_h.GHOSTTY_TERMINAL_DATA_KITTY_GRAPHICS(), pointer),
                "ghostty_terminal_get(kitty_graphics)");
        return pointer.get(ValueLayout.ADDRESS, 0);
    }

    long tickKittyAnimations(long nowMs) {
        try (var arena = Arena.ofConfined()) {
            var next = arena.allocate(ValueLayout.JAVA_LONG);
            var result = ghostty_vt_h.ghostty_kitty_graphics_animation_tick(kittyGraphics(arena), nowMs, next);
            if (result == ghostty_vt_h.GHOSTTY_NO_VALUE()) {
                return Long.MAX_VALUE;
            }
            requireGhosttySuccess(result, "ghostty_kitty_graphics_animation_tick");
            // A frame change invalidates image generations in the render snapshot.
            updateRenderState();
            return next.get(ValueLayout.JAVA_LONG, 0);
        }
    }

    private void updateKittyPlacements(Arena arena) {
        var generation = arena.allocate(ValueLayout.JAVA_LONG);
        requireGhosttySuccess(
                ghostty_vt_h.ghostty_render_state_get(renderState, ghostty_vt_h.GHOSTTY_RENDER_STATE_DATA_IMAGE_PLACEMENTS_GENERATION(), generation),
                "ghostty_render_state_get(image_placements_generation)");
        var current = generation.get(ValueLayout.JAVA_LONG, 0);
        if (placements != null && current == placementGeneration) {
            return;
        }

        var iterator = arena.allocateFrom(ValueLayout.ADDRESS, imageIterator);
        requireGhosttySuccess(
                ghostty_vt_h.ghostty_render_state_get(renderState, ghostty_vt_h.GHOSTTY_RENDER_STATE_DATA_IMAGE_ITERATOR(), iterator),
                "ghostty_render_state_get(image_iterator)");
        if (!ghostty_vt_h.ghostty_render_state_image_iterator_next(imageIterator)) {
            placements = List.of();
            kittyImageCache = Map.of();
            placementGeneration = current;
            return;
        }

        var graphics = kittyGraphics(arena);
        var query = new ImageQuery(arena, 15);
        var protocol = query.field(ghostty_vt_h.GHOSTTY_RENDER_STATE_IMAGE_DATA_PROTOCOL());
        var id = query.field(ghostty_vt_h.GHOSTTY_RENDER_STATE_IMAGE_DATA_IMAGE_ID());
        var imageGeneration = query.field(ghostty_vt_h.GHOSTTY_RENDER_STATE_IMAGE_DATA_IMAGE_GENERATION(), ValueLayout.JAVA_LONG);
        var layer = query.field(ghostty_vt_h.GHOSTTY_RENDER_STATE_IMAGE_DATA_LAYER());
        var z = query.field(ghostty_vt_h.GHOSTTY_RENDER_STATE_IMAGE_DATA_Z());
        var col = query.field(ghostty_vt_h.GHOSTTY_RENDER_STATE_IMAGE_DATA_VIEWPORT_COL());
        var row = query.field(ghostty_vt_h.GHOSTTY_RENDER_STATE_IMAGE_DATA_VIEWPORT_ROW());
        var offsetX = query.field(ghostty_vt_h.GHOSTTY_RENDER_STATE_IMAGE_DATA_CELL_OFFSET_X());
        var offsetY = query.field(ghostty_vt_h.GHOSTTY_RENDER_STATE_IMAGE_DATA_CELL_OFFSET_Y());
        var width = query.field(ghostty_vt_h.GHOSTTY_RENDER_STATE_IMAGE_DATA_PIXEL_WIDTH());
        var height = query.field(ghostty_vt_h.GHOSTTY_RENDER_STATE_IMAGE_DATA_PIXEL_HEIGHT());
        var sourceX = query.field(ghostty_vt_h.GHOSTTY_RENDER_STATE_IMAGE_DATA_SOURCE_X());
        var sourceY = query.field(ghostty_vt_h.GHOSTTY_RENDER_STATE_IMAGE_DATA_SOURCE_Y());
        var sourceWidth = query.field(ghostty_vt_h.GHOSTTY_RENDER_STATE_IMAGE_DATA_SOURCE_WIDTH());
        var sourceHeight = query.field(ghostty_vt_h.GHOSTTY_RENDER_STATE_IMAGE_DATA_SOURCE_HEIGHT());

        var visible = new HashMap<Integer, KittyImage>();
        var next = new ArrayList<KittyPlacement>();
        do {
            requireGhosttySuccess(
                    ghostty_vt_h.ghostty_render_state_image_get_multi(imageIterator, query.count, query.keys, query.values, MemorySegment.NULL),
                    "ghostty_render_state_image_get_multi");
            if (protocol.get(ValueLayout.JAVA_INT, 0) != ghostty_vt_h.GHOSTTY_IMAGE_PROTOCOL_KITTY()) {
                continue;
            }
            var imageId = id.get(ValueLayout.JAVA_INT, 0);
            var frame = visible.computeIfAbsent(imageId, key -> {
                var version = imageGeneration.get(ValueLayout.JAVA_LONG, 0);
                var cached = kittyImageCache.get(key);
                if (cached != null && cached.generation == version) {
                    return cached;
                }
                var handle = ghostty_vt_h.ghostty_kitty_graphics_image(graphics, key);
                if (handle.equals(MemorySegment.NULL)) {
                    return null;
                }
                var pixels = new ImageQuery(arena, 4);
                var w = pixels.field(ghostty_vt_h.GHOSTTY_KITTY_GRAPHICS_IMAGE_DATA_WIDTH());
                var h = pixels.field(ghostty_vt_h.GHOSTTY_KITTY_GRAPHICS_IMAGE_DATA_HEIGHT());
                var format = pixels.field(ghostty_vt_h.GHOSTTY_KITTY_GRAPHICS_IMAGE_DATA_FORMAT());
                var data = pixels.field(ghostty_vt_h.GHOSTTY_KITTY_GRAPHICS_IMAGE_DATA_PIXELS(), GhosttyString.layout());
                if (ghostty_vt_h.ghostty_kitty_graphics_image_get_multi(handle, pixels.count, pixels.keys, pixels.values, MemorySegment.NULL) != GHOSTTY_SUCCESS) {
                    return null;
                }
                return updateKittyImage(cached, version, w.get(ValueLayout.JAVA_INT, 0), h.get(ValueLayout.JAVA_INT, 0),
                        format.get(ValueLayout.JAVA_INT, 0), GhosttyString.ptr(data), GhosttyString.len(data));
            });
            if (frame != null) {
                next.add(new KittyPlacement(imageId, layer.get(ValueLayout.JAVA_INT, 0), z.get(ValueLayout.JAVA_INT, 0),
                        col.get(ValueLayout.JAVA_INT, 0), row.get(ValueLayout.JAVA_INT, 0),
                        Integer.toUnsignedLong(offsetX.get(ValueLayout.JAVA_INT, 0)), Integer.toUnsignedLong(offsetY.get(ValueLayout.JAVA_INT, 0)),
                        Integer.toUnsignedLong(width.get(ValueLayout.JAVA_INT, 0)), Integer.toUnsignedLong(height.get(ValueLayout.JAVA_INT, 0)),
                        Integer.toUnsignedLong(sourceX.get(ValueLayout.JAVA_INT, 0)), Integer.toUnsignedLong(sourceY.get(ValueLayout.JAVA_INT, 0)),
                        Integer.toUnsignedLong(sourceWidth.get(ValueLayout.JAVA_INT, 0)), Integer.toUnsignedLong(sourceHeight.get(ValueLayout.JAVA_INT, 0)),
                        frame.image));
            }
        } while (ghostty_vt_h.ghostty_render_state_image_iterator_next(imageIterator));
        next.sort(KITTY_PLACEMENT_ORDER);
        placements = next;
        kittyImageCache = visible;
        placementGeneration = current;
    }

    private static KittyImage updateKittyImage(KittyImage cached, long generation, int width, int height,
                                              int format, MemorySegment data, long dataLength) {
        var pixelCount = (long) width * height;
        var bytesPerPixel = format == ghostty_vt_h.GHOSTTY_KITTY_IMAGE_FORMAT_RGB()
                ? 3
                : format == ghostty_vt_h.GHOSTTY_KITTY_IMAGE_FORMAT_RGBA() ? 4 : 0;
        if (width <= 0
                || height <= 0
                || pixelCount > Integer.MAX_VALUE / 4
                || bytesPerPixel == 0
                || dataLength != pixelCount * bytesPerPixel
                || data.equals(MemorySegment.NULL)) {
            return null;
        }

        // Ghostty owns the source until the next write or animation tick. JavaFX draws later.
        var source = data.reinterpret(dataLength);
        if (cached != null && cached.pixels.getWidth() == width && cached.pixels.getHeight() == height
                && Platform.isFxApplicationThread()) {
            cached.pixels.updateBuffer(buffer -> {
                copyKittyPixels(source, bytesPerPixel, buffer.getBuffer().array());
                return null;
            });
            cached.generation = generation;
            return cached;
        }

        // A detached view can be constructed off the FX thread. Fill the initial buffer before publishing it.
        var argb = new int[(int) pixelCount];
        copyKittyPixels(source, bytesPerPixel, argb);
        return new KittyImage(generation, width, height, argb);
    }

    private static void copyKittyPixels(MemorySegment source, int bytesPerPixel, int[] argb) {
        if (bytesPerPixel == 3) {
            for (var i = 0; i < argb.length; i++) {
                var offset = i * 3;
                var red = Byte.toUnsignedInt(source.get(ValueLayout.JAVA_BYTE, offset));
                var green = Byte.toUnsignedInt(source.get(ValueLayout.JAVA_BYTE, offset + 1));
                var blue = Byte.toUnsignedInt(source.get(ValueLayout.JAVA_BYTE, offset + 2));
                argb[i] = 0xff000000 | red << 16 | green << 8 | blue;
            }
            return;
        }

        for (var i = 0; i < argb.length; i++) {
            var rgba = source.getAtIndex(RGBA, i);
            var alpha = rgba & 0xff;
            if (alpha == 255) {
                argb[i] = Integer.rotateRight(rgba, 8);
            } else {
                var red = ((rgba >>> 24) * alpha + 127) / 255;
                var green = ((rgba >>> 16 & 0xff) * alpha + 127) / 255;
                var blue = ((rgba >>> 8 & 0xff) * alpha + 127) / 255;
                argb[i] = alpha << 24 | red << 16 | green << 8 | blue;
            }
        }
    }

    private void drawKittyPlacements(GraphicsContext graphics, TerminalView.FontMetrics metrics, int layer) {
        var scaleX = metrics.cellWidthPx() / (double) physicalCellWidthPx;
        var scaleY = metrics.cellHeightPx() / (double) physicalCellHeightPx;
        for (var placement : placements) {
            if (placement.layer() != layer) {
                continue;
            }
            graphics.drawImage(
                    placement.image(),
                    placement.sourceX(),
                    placement.sourceY(),
                    placement.sourceWidth(),
                    placement.sourceHeight(),
                    placement.column() * (double) metrics.cellWidthPx() + placement.offsetX() * scaleX,
                    (placement.row() - scrollOffsetRows) * metrics.cellHeightPx() + placement.offsetY() * scaleY,
                    placement.width() * scaleX,
                    placement.height() * scaleY);
        }
    }

    BlinkState render(
            GraphicsContext graphics,
            double width,
            double height,
            TerminalView.FontMetrics metrics,
            KeyInput.Preedit preedit,
            Selection hoveredLink,
            List<TerminalLinkMatcher> linkMatchers,
            SearchResult searchResult,
            int selectedSearchMatch,
            boolean focused,
            TerminalTheme theme,
            boolean cursorBlinkVisible,
            boolean textBlinkVisible,
            boolean scrollbarActive,
            double scrollbarReservedWidthPx,
            double minScrollbarHeightPx,
            int promptNavigationHighlightRow) {
        graphics.setFont(metrics.regular());

        try (var arena = Arena.ofConfined()) {
            var colors = GhosttyRenderStateColors.allocate(arena);
            GhosttyRenderStateColors.size(colors, GhosttyRenderStateColors.sizeof());
            requireGhosttySuccess(
                    ghostty_vt_h.ghostty_render_state_get(
                            renderState,
                            ghostty_vt_h.GHOSTTY_RENDER_STATE_DATA_COLORS(),
                            colors),
                    "ghostty_render_state_get(colors)");

            var defaultBackground = toFxColor(GhosttyRenderStateColors.background(colors));
            graphics.setFill(defaultBackground);
            graphics.fillRect(0, 0, width, height);

            updateKittyPlacements(arena);
            drawKittyPlacements(graphics, metrics, ghostty_vt_h.GHOSTTY_IMAGE_LAYER_BELOW_BACKGROUND());

            var rowIteratorPointer = arena.allocate(ValueLayout.ADDRESS);
            rowIteratorPointer.set(ValueLayout.ADDRESS, 0, rowIterator);
            requireGhosttySuccess(
                    ghostty_vt_h.ghostty_render_state_get(
                            renderState,
                            ghostty_vt_h.GHOSTTY_RENDER_STATE_DATA_ROW_ITERATOR(),
                            rowIteratorPointer),
                    "ghostty_render_state_get(row_iterator)");

            var rowCellsPointer = arena.allocate(ValueLayout.ADDRESS);
            rowCellsPointer.set(ValueLayout.ADDRESS, 0, rowCells);
            var style = GhosttyStyle.allocate(arena);
            var foreground = GhosttyColorRgb.allocate(arena);
            var background = GhosttyColorRgb.allocate(arena);
            var swappedColor = GhosttyColorRgb.allocate(arena);
            var selectedValue = arena.allocate(ValueLayout.JAVA_BOOLEAN);
            var graphemeBuffer = GhosttyBuffer.allocate(arena);
            var graphemeBytesCapacity = MAX_GRAPHEME_CODEPOINTS * 4;
            var graphemeBytes = arena.allocate(graphemeBytesCapacity);
            var rawRow = arena.allocate(ValueLayout.JAVA_LONG);
            var rowHasHyperlink = arena.allocate(ValueLayout.JAVA_BOOLEAN);
            var rawCell = arena.allocate(ValueLayout.JAVA_LONG);
            var cellHasHyperlink = arena.allocate(ValueLayout.JAVA_BOOLEAN);
            var scrollbar = GhosttyTerminalScrollbar.allocate(arena);
            var viewportTop = ghostty_vt_h.ghostty_terminal_get(terminal, ghostty_vt_h.GHOSTTY_TERMINAL_DATA_SCROLLBAR(), scrollbar) == GHOSTTY_SUCCESS
                    ? Math.toIntExact(GhosttyTerminalScrollbar.offset(scrollbar))
                    : 0;
            var visibleRows = Math.max(1, (int) Math.ceil(height / metrics.cellHeightPx()));
            var linkResult = linkMatcherResult(linkMatchers, viewportTop, viewportTop + visibleRows);
            var highlightedViewportRow = promptNavigationHighlightRow >= viewportTop
                    && promptNavigationHighlightRow < viewportTop + visibleRows
                            ? promptNavigationHighlightRow - viewportTop
                            : -1;
            var cursor = renderStateCursor(metrics, height);
            var cursorX = cursor == null
                    ? -1
                    : Short.toUnsignedInt(GhosttyRenderStateCursor.viewport_x(cursor));
            var cursorY = cursor == null
                    ? -1
                    : Short.toUnsignedInt(GhosttyRenderStateCursor.viewport_y(cursor));
            var preeditCellCount = preedit.text().codePointCount(0, preedit.text().length());
            var cursorText = "";
            var cursorBold = false;
            var cursorItalic = false;
            var hasCursorBlink = focused && cursor != null && GhosttyRenderStateCursor.blinking(cursor);
            var hasTextBlink = false;

            var splitCellRendering = false;
            for (var placement : placements) {
                if (placement.layer() == ghostty_vt_h.GHOSTTY_IMAGE_LAYER_BELOW_TEXT()) {
                    splitCellRendering = true;
                    break;
                }
            }
            for (var pass = 0; pass < (splitCellRendering ? 2 : 1); pass++) {
                var backgroundOnly = splitCellRendering && pass == 0;
                if (pass > 0) {
                    drawKittyPlacements(graphics, metrics, ghostty_vt_h.GHOSTTY_IMAGE_LAYER_BELOW_TEXT());
                    rowIteratorPointer.set(ValueLayout.ADDRESS, 0, rowIterator);
                    requireGhosttySuccess(
                            ghostty_vt_h.ghostty_render_state_get(
                                    renderState,
                                    ghostty_vt_h.GHOSTTY_RENDER_STATE_DATA_ROW_ITERATOR(),
                                    rowIteratorPointer),
                            "ghostty_render_state_get(row_iterator)");
                }

                // Overscan is requested only below, so iterator indices still equal viewport rows.
                var y = -scrollOffsetRows * metrics.cellHeightPx();
                var viewportY = 0;
                while (ghostty_vt_h.ghostty_render_state_row_iterator_next(rowIterator)) {
                    requireGhosttySuccess(
                            ghostty_vt_h.ghostty_render_state_row_get(
                                    rowIterator,
                                    ghostty_vt_h.GHOSTTY_RENDER_STATE_ROW_DATA_RAW(),
                                    rawRow),
                            "ghostty_render_state_row_get(raw)");
                    requireGhosttySuccess(
                            ghostty_vt_h.ghostty_row_get(
                                    rawRow.get(ValueLayout.JAVA_LONG, 0),
                                    ghostty_vt_h.GHOSTTY_ROW_DATA_HYPERLINK(),
                                    rowHasHyperlink),
                            "ghostty_row_get(hyperlink)");
                    var rowMayHaveHyperlink = rowHasHyperlink.get(ValueLayout.JAVA_BOOLEAN, 0);
                    if ((!splitCellRendering || backgroundOnly) && viewportY == highlightedViewportRow) {
                        graphics.setFill(applyOpacity(theme.foreground(), 0.16));
                        graphics.fillRect(0, y, Math.max(0.0, width - scrollbarReservedWidthPx), metrics.cellHeightPx());
                    }

                    requireGhosttySuccess(
                            ghostty_vt_h.ghostty_render_state_row_get(
                                    rowIterator,
                                    ghostty_vt_h.GHOSTTY_RENDER_STATE_ROW_DATA_CELLS(),
                                    rowCellsPointer),
                            "ghostty_render_state_row_get(cells)");

                    var x = 0.0;
                    var viewportX = 0;
                    while (ghostty_vt_h.ghostty_render_state_row_cells_next(rowCells)) {
                        var screenPoint = new Selection.ScreenPoint(viewportX, viewportTop + viewportY);
                        requireGhosttySuccess(
                                ghostty_vt_h.ghostty_render_state_row_cells_get(
                                        rowCells,
                                        ghostty_vt_h.GHOSTTY_RENDER_STATE_ROW_CELLS_DATA_SELECTED(),
                                        selectedValue),
                                "ghostty_render_state_row_cells_get(selected)");
                        var selected = selectedValue.get(ValueLayout.JAVA_BOOLEAN, 0);
                        var hovered = contains(hoveredLink, screenPoint);
                        var matchedLink = linkResult.matchIndex(screenPoint) >= 0;
                        var searchMatch = searchResult.matchIndex(screenPoint);
                        var searchHighlighted = searchMatch >= 0;
                        var currentSearchMatch = searchMatch == selectedSearchMatch;
                        var preeditCell = cursor != null
                                && preeditCellCount > 0
                                && viewportY == cursorY
                                && viewportX >= cursorX
                                && viewportX < cursorX + preeditCellCount;
                        GhosttyBuffer.ptr(graphemeBuffer, graphemeBytes);
                        GhosttyBuffer.cap(graphemeBuffer, graphemeBytesCapacity);
                        GhosttyBuffer.len(graphemeBuffer, 0);
                        var graphemeResult = ghostty_vt_h.ghostty_render_state_row_cells_get(
                                rowCells,
                                ghostty_vt_h.GHOSTTY_RENDER_STATE_ROW_CELLS_DATA_GRAPHEMES_UTF8(),
                                graphemeBuffer);
                        if (graphemeResult == ghostty_vt_h.GHOSTTY_OUT_OF_SPACE()) {
                            graphemeBytesCapacity = Math.toIntExact(GhosttyBuffer.len(graphemeBuffer));
                            graphemeBytes = arena.allocate(graphemeBytesCapacity);
                            GhosttyBuffer.ptr(graphemeBuffer, graphemeBytes);
                            GhosttyBuffer.cap(graphemeBuffer, graphemeBytesCapacity);
                            GhosttyBuffer.len(graphemeBuffer, 0);
                            requireGhosttySuccess(
                                    ghostty_vt_h.ghostty_render_state_row_cells_get(
                                            rowCells,
                                            ghostty_vt_h.GHOSTTY_RENDER_STATE_ROW_CELLS_DATA_GRAPHEMES_UTF8(),
                                            graphemeBuffer),
                                    "ghostty_render_state_row_cells_get(graphemes_utf8)");
                        } else {
                            requireGhosttySuccess(graphemeResult, "ghostty_render_state_row_cells_get(graphemes_utf8)");
                        }
                        var graphemeByteLength = GhosttyBuffer.len(graphemeBuffer);
                        if (graphemeByteLength == 0) {
                            if (!splitCellRendering || backgroundOnly) {
                                if (selected) {
                                    graphics.setFill(theme.selectionColor());
                                    graphics.fillRect(x, y, metrics.cellWidthPx(), metrics.cellHeightPx());
                                } else if (ghostty_vt_h.ghostty_render_state_row_cells_get(
                                        rowCells,
                                        ghostty_vt_h.GHOSTTY_RENDER_STATE_ROW_CELLS_DATA_BG_COLOR(),
                                        background) == GHOSTTY_SUCCESS) {
                                    graphics.setFill(toFxColor(background));
                                    graphics.fillRect(x, y, metrics.cellWidthPx(), metrics.cellHeightPx());
                                }
                                if (!selected && searchHighlighted) {
                                    drawSearchHighlightBackground(
                                            graphics,
                                            x,
                                            y,
                                            metrics,
                                            theme,
                                            currentSearchMatch);
                                }
                            }
                            x += metrics.cellWidthPx();
                            viewportX++;
                            continue;
                        }

                        requireGhosttySuccess(
                                ghostty_vt_h.ghostty_render_state_row_cells_get(
                                        rowCells,
                                        ghostty_vt_h.GHOSTTY_RENDER_STATE_ROW_CELLS_DATA_STYLE(),
                                        style),
                                "ghostty_render_state_row_cells_get(style)");

                        MemorySegment.copy(
                                GhosttyRenderStateColors.foreground(colors),
                                0,
                                foreground,
                                0,
                                GhosttyColorRgb.sizeof());
                        ghostty_vt_h.ghostty_render_state_row_cells_get(
                                rowCells,
                                ghostty_vt_h.GHOSTTY_RENDER_STATE_ROW_CELLS_DATA_FG_COLOR(),
                                foreground);

                        var hasBackground = ghostty_vt_h.ghostty_render_state_row_cells_get(
                                rowCells,
                                ghostty_vt_h.GHOSTTY_RENDER_STATE_ROW_CELLS_DATA_BG_COLOR(),
                                background) == GHOSTTY_SUCCESS;
                        if (!hasBackground) {
                            MemorySegment.copy(
                                    GhosttyRenderStateColors.background(colors),
                                    0,
                                    background,
                                    0,
                                    GhosttyColorRgb.sizeof());
                        }

                        var flags = GhosttyStyle.flags(style);
                        if ((flags & ghostty_vt_h.GHOSTTY_STYLE_FLAG_INVERSE()) != 0) {
                            MemorySegment.copy(background, 0, swappedColor, 0, GhosttyColorRgb.sizeof());
                            MemorySegment.copy(foreground, 0, background, 0, GhosttyColorRgb.sizeof());
                            MemorySegment.copy(swappedColor, 0, foreground, 0, GhosttyColorRgb.sizeof());
                            hasBackground = true;
                        }

                        if (!splitCellRendering || backgroundOnly) {
                            if (selected || hasBackground) {
                                graphics.setFill(selected ? theme.selectionColor() : toFxColor(background));
                                graphics.fillRect(x, y, metrics.cellWidthPx(), metrics.cellHeightPx());
                            }
                            if (!selected && searchHighlighted) {
                                drawSearchHighlightBackground(
                                        graphics,
                                        x,
                                        y,
                                        metrics,
                                        theme,
                                        currentSearchMatch);
                            }
                            if (backgroundOnly) {
                                x += metrics.cellWidthPx();
                                viewportX++;
                                continue;
                            }
                        }

                        var faint = (flags & ghostty_vt_h.GHOSTTY_STYLE_FLAG_FAINT()) != 0;
                        var visible = (flags & ghostty_vt_h.GHOSTTY_STYLE_FLAG_INVISIBLE()) == 0;
                        var textBlinking = visible && (flags & ghostty_vt_h.GHOSTTY_STYLE_FLAG_BLINK()) != 0;
                        hasTextBlink |= textBlinking;
                        var textBlinkHidden = textBlinking && !textBlinkVisible && faint;
                        var faintFactor = faint || (textBlinking && !textBlinkVisible) ? theme.faintOpacity() : 1.0;

                        if (visible && !textBlinkHidden) {
                            var renderedText = new String(
                                    GhosttyBuffer.ptr(graphemeBuffer)
                                            .reinterpret(graphemeByteLength)
                                            .toArray(ValueLayout.JAVA_BYTE),
                                    StandardCharsets.UTF_8);
                            if (renderedText.codePointAt(0) == 0x10EEEE) {
                                x += metrics.cellWidthPx();
                                viewportX++;
                                continue;
                            }
                            var bold = (flags & ghostty_vt_h.GHOSTTY_STYLE_FLAG_BOLD()) != 0;
                            var italic = (flags & ghostty_vt_h.GHOSTTY_STYLE_FLAG_ITALIC()) != 0;
                            if (cursor != null && viewportX == cursorX && viewportY == cursorY) {
                                cursorText = renderedText;
                                cursorBold = bold;
                                cursorItalic = italic;
                            }
                            var baseline = y + metrics.baselineOffsetPx();
                            if (!preeditCell) {
                                var baseTextColor = selected ? theme.selectionText() : toFxColor(foreground);
                                var textColor = applyOpacity(baseTextColor, faintFactor);
                                graphics.setFill(textColor);
                                var codePoint = renderedText.codePointAt(0);
                                if (Character.charCount(codePoint) == renderedText.length() && codePoint >= 0x2580 && codePoint <= 0x259F) {
                                    drawBlockElement(graphics, codePoint, x, y, metrics, textColor);
                                } else {
                                    graphics.setFont(metrics.forStyle(bold, italic));
                                    graphics.fillText(renderedText, x, baseline);
                                }
                                if ((flags & (ghostty_vt_h.GHOSTTY_STYLE_UNDERLINE_MASK()
                                        | ghostty_vt_h.GHOSTTY_STYLE_FLAG_STRIKETHROUGH()
                                        | ghostty_vt_h.GHOSTTY_STYLE_FLAG_OVERLINE())) != 0) {
                                    drawTextDecorations(graphics, x, y, metrics, style, flags, selected, baseTextColor, textColor, theme, faintFactor);
                                } else {
                                    var osc8Link = false;
                                    if (rowMayHaveHyperlink) {
                                        requireGhosttySuccess(
                                                ghostty_vt_h.ghostty_render_state_row_cells_get(
                                                        rowCells,
                                                        ghostty_vt_h.GHOSTTY_RENDER_STATE_ROW_CELLS_DATA_RAW(),
                                                        rawCell),
                                                "ghostty_render_state_row_cells_get(raw)");
                                        requireGhosttySuccess(
                                                ghostty_vt_h.ghostty_cell_get(
                                                        rawCell.get(ValueLayout.JAVA_LONG, 0),
                                                        ghostty_vt_h.GHOSTTY_CELL_DATA_HAS_HYPERLINK(),
                                                        cellHasHyperlink),
                                                "ghostty_cell_get(has_hyperlink)");
                                        osc8Link = cellHasHyperlink.get(ValueLayout.JAVA_BOOLEAN, 0);
                                    }
                                    if (matchedLink || osc8Link) {
                                        var linkUnderlineOpacity = hovered
                                                ? theme.hoveredLinkUnderlineOpacity()
                                                : (osc8Link ? theme.osc8LinkUnderlineOpacity() : theme.matchedLinkUnderlineOpacity());
                                        if (linkUnderlineOpacity > 0.0) {
                                            graphics.setStroke(applyOpacity(baseTextColor, faintFactor * linkUnderlineOpacity));
                                            drawUnderline(graphics, x, y + metrics.cellHeightPx() - 2.5, metrics.cellWidthPx(), ghostty_vt_h.GHOSTTY_SGR_UNDERLINE_DOTTED());
                                        }
                                    }
                                }
                            }
                        }
                        x += metrics.cellWidthPx();
                        viewportX++;
                    }

                    if (!backgroundOnly) {
                        drawSearchHighlightBorders(
                                graphics,
                                y,
                                metrics,
                                theme,
                                searchResult,
                                selectedSearchMatch,
                                viewportTop + viewportY);
                    }
                    y += metrics.cellHeightPx();
                    viewportY++;
                }
            }

            renderCursor(graphics, metrics, colors, focused, theme, cursorBlinkVisible, cursor, cursorText, cursorBold, cursorItalic);
            graphics.setFont(metrics.regular());
            renderPreedit(graphics, metrics, preedit, cursor, theme);
            drawKittyPlacements(graphics, metrics, ghostty_vt_h.GHOSTTY_IMAGE_LAYER_ABOVE_TEXT());

            var scrollbarInfo = scrollbarInfo(width, height, scrollbarReservedWidthPx, minScrollbarHeightPx);
            if (scrollbarInfo != null && scrollbarInfo.scrollable()) {
                graphics.setFill(scrollbarActive ? theme.scrollbarActiveColor() : theme.scrollbarColor());
                graphics.fillRoundRect(
                        scrollbarInfo.thumbX(),
                        scrollbarInfo.thumbY(),
                        TerminalView.SCROLLBAR_WIDTH_PX,
                        scrollbarInfo.thumbHeight(),
                        TerminalView.SCROLLBAR_ARC_PX,
                        TerminalView.SCROLLBAR_ARC_PX);
            }
            return new BlinkState(hasCursorBlink, hasTextBlink);
        }
    }

    TerminalView.CursorLocation currentCursorLocation(TerminalView.FontMetrics metrics, double height) {
        var cursor = renderStateCursor(metrics, height);
        if (cursor == null) {
            return null;
        }

        var cellX = Short.toUnsignedInt(GhosttyRenderStateCursor.viewport_x(cursor));
        var cellY = Short.toUnsignedInt(GhosttyRenderStateCursor.viewport_y(cursor));
        return new TerminalView.CursorLocation(
                cellX,
                cellY,
                cellX * (double) metrics.cellWidthPx(),
                (cellY - scrollOffsetRows) * metrics.cellHeightPx());
    }

    private byte[] encodeMouseButton(int action, int button, double x, double y, short mods) {
        try (var arena = Arena.ofConfined()) {
            requireGhosttySuccess(ghostty_vt_h.ghostty_mouse_event_set_action(mouseEvent, action), "ghostty_mouse_event_set_action");
            if (action == ghostty_vt_h.GHOSTTY_MOUSE_ACTION_MOTION() && button == ghostty_vt_h.GHOSTTY_MOUSE_BUTTON_UNKNOWN()) {
                requireGhosttySuccess(ghostty_vt_h.ghostty_mouse_event_clear_button(mouseEvent), "ghostty_mouse_event_clear_button");
            } else {
                requireGhosttySuccess(ghostty_vt_h.ghostty_mouse_event_set_button(mouseEvent, button), "ghostty_mouse_event_set_button");
            }
            requireGhosttySuccess(ghostty_vt_h.ghostty_mouse_event_set_mods(mouseEvent, mods), "ghostty_mouse_event_set_mods");
            var position = GhosttyMousePosition.allocate(arena);
            GhosttyMousePosition.x(position, (float) x);
            GhosttyMousePosition.y(position, (float) y);
            requireGhosttySuccess(ghostty_vt_h.ghostty_mouse_event_set_position(mouseEvent, position), "ghostty_mouse_event_set_position");

            var written = arena.allocate(ValueLayout.JAVA_LONG);
            var buffer = arena.allocate(KEY_BUFFER_SIZE);
            var result = ghostty_vt_h.ghostty_mouse_encoder_encode(
                    mouseEncoder,
                    mouseEvent,
                    buffer,
                    buffer.byteSize(),
                    written);
            if (result == ghostty_vt_h.GHOSTTY_OUT_OF_SPACE()) {
                var required = written.get(ValueLayout.JAVA_LONG, 0);
                buffer = arena.allocate(required);
                requireGhosttySuccess(
                        ghostty_vt_h.ghostty_mouse_encoder_encode(
                                mouseEncoder,
                                mouseEvent,
                                buffer,
                                buffer.byteSize(),
                                written),
                        "ghostty_mouse_encoder_encode");
            } else {
                requireGhosttySuccess(result, "ghostty_mouse_encoder_encode");
            }

            var length = Math.toIntExact(written.get(ValueLayout.JAVA_LONG, 0));
            if (length == 0) {
                return new byte[0];
            }
            return buffer.asSlice(0, length).toArray(ValueLayout.JAVA_BYTE);
        }
    }

    private void refreshMouseEncoder(
            boolean anyButtonPressed,
            double widthPx,
            double heightPx,
            TerminalView.FontMetrics metrics,
            double scrollbarReservedWidthPx) {
        requireGhosttySuccess(ghostty_vt_h.ghostty_mouse_encoder_set_from_terminal(mouseEncoder, terminal), "ghostty_mouse_encoder_set_from_terminal");
        try (var arena = Arena.ofConfined()) {
            var size = GhosttyMouseEncoderSize.allocate(arena);
            GhosttyMouseEncoderSize.size(size, GhosttyMouseEncoderSize.sizeof());
            GhosttyMouseEncoderSize.screen_width(size, Math.max(1, (int) Math.ceil(widthPx)));
            GhosttyMouseEncoderSize.screen_height(size, Math.max(1, (int) Math.ceil(heightPx)));
            GhosttyMouseEncoderSize.cell_width(size, metrics.cellWidthPx());
            GhosttyMouseEncoderSize.cell_height(size, metrics.cellHeightPx());
            GhosttyMouseEncoderSize.padding_top(size, 0);
            GhosttyMouseEncoderSize.padding_bottom(size, 0);
            GhosttyMouseEncoderSize.padding_right(size, (int) Math.ceil(scrollbarReservedWidthPx));
            GhosttyMouseEncoderSize.padding_left(size, 0);
            requireGhosttySuccess(
                    ghostty_vt_h.ghostty_mouse_encoder_set(mouseEncoder, ghostty_vt_h.GHOSTTY_MOUSE_ENCODER_OPT_SIZE(), size),
                    "ghostty_mouse_encoder_set");

            var anyPressed = arena.allocate(ValueLayout.JAVA_BOOLEAN);
            anyPressed.set(ValueLayout.JAVA_BOOLEAN, 0, anyButtonPressed);
            requireGhosttySuccess(
                    ghostty_vt_h.ghostty_mouse_encoder_set(mouseEncoder, ghostty_vt_h.GHOSTTY_MOUSE_ENCODER_OPT_ANY_BUTTON_PRESSED(), anyPressed),
                    "ghostty_mouse_encoder_set");
        }
    }

    private void refreshKeyEncoder(boolean macOptionAsAlt) {
        requireGhosttySuccess(ghostty_vt_h.ghostty_key_encoder_set_from_terminal(keyEncoder, terminal), "ghostty_key_encoder_set_from_terminal");
        try (var arena = Arena.ofConfined()) {
            var option = arena.allocate(ValueLayout.JAVA_INT);
            option.set(
                    ValueLayout.JAVA_INT,
                    0,
                    macOptionAsAlt
                            ? ghostty_vt_h.GHOSTTY_OPTION_AS_ALT_TRUE()
                            : ghostty_vt_h.GHOSTTY_OPTION_AS_ALT_FALSE());
            requireGhosttySuccess(
                    ghostty_vt_h.ghostty_key_encoder_set(keyEncoder, ghostty_vt_h.GHOSTTY_KEY_ENCODER_OPT_MACOS_OPTION_AS_ALT(), option),
                    "ghostty_key_encoder_set");
        }
    }

    private MemorySegment activeSelection(Arena arena) {
        var selection = GhosttySelection.allocate(arena);
        var result = ghostty_vt_h.ghostty_terminal_get(
                terminal,
                ghostty_vt_h.GHOSTTY_TERMINAL_DATA_SELECTION(),
                selection);
        if (result == ghostty_vt_h.GHOSTTY_NO_VALUE()) {
            return MemorySegment.NULL;
        }

        requireGhosttySuccess(result, "ghostty_terminal_get(selection)");
        return selection;
    }

    private void setActiveSelection(MemorySegment selection) {
        requireGhosttySuccess(
                ghostty_vt_h.ghostty_terminal_set(
                        terminal,
                        ghostty_vt_h.GHOSTTY_TERMINAL_OPT_SELECTION(),
                        selection),
                "ghostty_terminal_set(selection)");
    }

    private MemorySegment selectionGestureEvent(Arena arena, int type) {
        var eventPointer = arena.allocate(ValueLayout.ADDRESS);
        requireGhosttySuccess(
                ghostty_vt_h.ghostty_selection_gesture_event_new(MemorySegment.NULL, eventPointer, type),
                "ghostty_selection_gesture_event_new");
        return eventPointer.get(ValueLayout.ADDRESS, 0);
    }

    private boolean applySelectionGestureEvent(Arena arena, MemorySegment event, boolean clearOnNoSelection) {
        var selection = GhosttySelection.allocate(arena);
        var result = ghostty_vt_h.ghostty_selection_gesture_event(selectionGesture, terminal, event, selection);
        if (result == GHOSTTY_SUCCESS) {
            setActiveSelection(selection);
            updateRenderState();
            return true;
        }

        if (result == ghostty_vt_h.GHOSTTY_NO_VALUE()) {
            if (clearOnNoSelection) {
                setActiveSelection(MemorySegment.NULL);
            }
            updateRenderState();
            return false;
        }

        requireGhosttySuccess(result, "ghostty_selection_gesture_event");
        return false;
    }

    private void setSelectionGestureRef(MemorySegment event, MemorySegment ref) {
        requireGhosttySuccess(
                ghostty_vt_h.ghostty_selection_gesture_event_set(
                        event,
                        ghostty_vt_h.GHOSTTY_SELECTION_GESTURE_EVENT_OPT_REF(),
                        ref),
                "ghostty_selection_gesture_event_set(ref)");
    }

    private static void setSelectionGesturePosition(MemorySegment event, Arena arena, double x, double y) {
        var position = GhosttySurfacePosition.allocate(arena);
        GhosttySurfacePosition.x(position, x);
        GhosttySurfacePosition.y(position, y);
        requireGhosttySuccess(
                ghostty_vt_h.ghostty_selection_gesture_event_set(
                        event,
                        ghostty_vt_h.GHOSTTY_SELECTION_GESTURE_EVENT_OPT_POSITION(),
                        position),
                "ghostty_selection_gesture_event_set(position)");
    }

    private static void setSelectionGestureDouble(MemorySegment event, Arena arena, int option, double value) {
        var nativeValue = arena.allocate(ValueLayout.JAVA_DOUBLE);
        nativeValue.set(ValueLayout.JAVA_DOUBLE, 0, value);
        requireGhosttySuccess(
                ghostty_vt_h.ghostty_selection_gesture_event_set(event, option, nativeValue),
                "ghostty_selection_gesture_event_set(double)");
    }

    private static void setSelectionGestureLong(MemorySegment event, Arena arena, int option, long value) {
        var nativeValue = arena.allocate(ValueLayout.JAVA_LONG);
        nativeValue.set(ValueLayout.JAVA_LONG, 0, value);
        requireGhosttySuccess(
                ghostty_vt_h.ghostty_selection_gesture_event_set(event, option, nativeValue),
                "ghostty_selection_gesture_event_set(long)");
    }

    private static void setSelectionGestureBoolean(MemorySegment event, Arena arena, int option, boolean value) {
        var nativeValue = arena.allocate(ValueLayout.JAVA_BOOLEAN);
        nativeValue.set(ValueLayout.JAVA_BOOLEAN, 0, value);
        requireGhosttySuccess(
                ghostty_vt_h.ghostty_selection_gesture_event_set(event, option, nativeValue),
                "ghostty_selection_gesture_event_set(boolean)");
    }

    private void setSelectionGestureGeometry(
            MemorySegment event,
            Arena arena,
            TerminalView.FontMetrics metrics,
            double heightPx) {
        var geometry = GhosttySelectionGestureGeometry.allocate(arena);
        GhosttySelectionGestureGeometry.columns(geometry, Math.max(1, columnCount()));
        GhosttySelectionGestureGeometry.cell_width(geometry, Math.max(1, metrics.cellWidthPx()));
        GhosttySelectionGestureGeometry.padding_left(geometry, 0);
        GhosttySelectionGestureGeometry.screen_height(geometry, Math.max(1, (int) Math.ceil(heightPx)));
        requireGhosttySuccess(
                ghostty_vt_h.ghostty_selection_gesture_event_set(
                        event,
                        ghostty_vt_h.GHOSTTY_SELECTION_GESTURE_EVENT_OPT_GEOMETRY(),
                        geometry),
                "ghostty_selection_gesture_event_set(geometry)");
    }

    private boolean writeGridRef(Arena arena, Selection.ScreenPoint point, MemorySegment outGridRef) {
        var coordinate = GhosttyPointCoordinate.allocate(arena);
        GhosttyPointCoordinate.x(coordinate, (short) point.x());
        GhosttyPointCoordinate.y(coordinate, point.y());
        var ghosttyPoint = GhosttyPoint.allocate(arena);
        GhosttyPoint.tag(ghosttyPoint, ghostty_vt_h.GHOSTTY_POINT_TAG_SCREEN());
        GhosttyPointValue.coordinate(GhosttyPoint.value(ghosttyPoint), coordinate);
        return ghostty_vt_h.ghostty_terminal_grid_ref(terminal, ghosttyPoint, outGridRef) == GHOSTTY_SUCCESS;
    }

    private Selection.ScreenPoint screenPoint(MemorySegment gridRef, Arena arena) {
        var coordinate = GhosttyPointCoordinate.allocate(arena);
        if (ghostty_vt_h.ghostty_terminal_point_from_grid_ref(
                terminal,
                gridRef,
                ghostty_vt_h.GHOSTTY_POINT_TAG_SCREEN(),
                coordinate) != GHOSTTY_SUCCESS) {
            return null;
        }

        return new Selection.ScreenPoint(
                Short.toUnsignedInt(GhosttyPointCoordinate.x(coordinate)),
                GhosttyPointCoordinate.y(coordinate));
    }

    private void appendLogicalLineRow(
            StringBuilder text,
            ArrayList<Selection.ScreenPoint> points,
            int row,
            int columns,
            Arena arena) {
        var lastTextColumn = lastTextColumn(row, columns, arena);
        for (var column = 0; column <= lastTextColumn; column++) {
            var point = new Selection.ScreenPoint(column, row);
            var grapheme = cellGrapheme(point, arena);
            if (grapheme.spacerCell()) {
                continue;
            }
            if (grapheme.text().isEmpty()) {
                text.append(' ');
                points.add(point);
            } else {
                var start = text.length();
                text.append(grapheme.text());
                for (var i = start; i < text.length(); i++) {
                    points.add(point);
                }
            }
        }
    }

    private int lastTextColumn(int row, int columns, Arena arena) {
        for (var column = columns - 1; column >= 0; column--) {
            if (cellCodePoint(new Selection.ScreenPoint(column, row), arena) != null) {
                return column;
            }
        }
        return -1;
    }

    private Integer cellCodePoint(Selection.ScreenPoint point, Arena arena) {
        var gridRef = gridRef(point, arena);
        if (gridRef == null) {
            return null;
        }

        var cell = arena.allocate(ValueLayout.JAVA_LONG);
        if (ghostty_vt_h.ghostty_grid_ref_cell(gridRef, cell) != GHOSTTY_SUCCESS) {
            return null;
        }

        var hasText = arena.allocate(ValueLayout.JAVA_BOOLEAN);
        requireGhosttySuccess(
                ghostty_vt_h.ghostty_cell_get(cell.get(ValueLayout.JAVA_LONG, 0), ghostty_vt_h.GHOSTTY_CELL_DATA_HAS_TEXT(), hasText),
                "ghostty_cell_get(has_text)");
        if (!hasText.get(ValueLayout.JAVA_BOOLEAN, 0)) {
            return null;
        }

        var codePoint = arena.allocate(ValueLayout.JAVA_INT);
        requireGhosttySuccess(
                ghostty_vt_h.ghostty_cell_get(cell.get(ValueLayout.JAVA_LONG, 0), ghostty_vt_h.GHOSTTY_CELL_DATA_CODEPOINT(), codePoint),
                "ghostty_cell_get(codepoint)");
        return codePoint.get(ValueLayout.JAVA_INT, 0);
    }

    private CellGrapheme cellGrapheme(Selection.ScreenPoint point, Arena arena) {
        var gridRef = gridRef(point, arena);
        if (gridRef == null) {
            return CellGrapheme.empty();
        }

        var cell = arena.allocate(ValueLayout.JAVA_LONG);
        if (ghostty_vt_h.ghostty_grid_ref_cell(gridRef, cell) != GHOSTTY_SUCCESS) {
            return CellGrapheme.empty();
        }

        var hasText = arena.allocate(ValueLayout.JAVA_BOOLEAN);
        requireGhosttySuccess(
                ghostty_vt_h.ghostty_cell_get(cell.get(ValueLayout.JAVA_LONG, 0), ghostty_vt_h.GHOSTTY_CELL_DATA_HAS_TEXT(), hasText),
                "ghostty_cell_get(has_text)");
        if (!hasText.get(ValueLayout.JAVA_BOOLEAN, 0)) {
            var wide = arena.allocate(ValueLayout.JAVA_INT);
            requireGhosttySuccess(
                    ghostty_vt_h.ghostty_cell_get(cell.get(ValueLayout.JAVA_LONG, 0), ghostty_vt_h.GHOSTTY_CELL_DATA_WIDE(), wide),
                    "ghostty_cell_get(wide)");
            return wide.get(ValueLayout.JAVA_INT, 0) == ghostty_vt_h.GHOSTTY_CELL_WIDE_SPACER_TAIL()
                    ? CellGrapheme.spacer()
                    : CellGrapheme.empty();
        }

        var length = arena.allocate(ValueLayout.JAVA_LONG);
        var buffer = arena.allocate(MemoryLayout.sequenceLayout(MAX_GRAPHEME_CODEPOINTS, ValueLayout.JAVA_INT));
        var result = ghostty_vt_h.ghostty_grid_ref_graphemes(gridRef, buffer, MAX_GRAPHEME_CODEPOINTS, length);
        if (result == ghostty_vt_h.GHOSTTY_OUT_OF_SPACE()) {
            buffer = arena.allocate(MemoryLayout.sequenceLayout(length.get(ValueLayout.JAVA_LONG, 0), ValueLayout.JAVA_INT));
            requireGhosttySuccess(
                    ghostty_vt_h.ghostty_grid_ref_graphemes(gridRef, buffer, length.get(ValueLayout.JAVA_LONG, 0), length),
                    "ghostty_grid_ref_graphemes");
        } else {
            requireGhosttySuccess(result, "ghostty_grid_ref_graphemes");
        }

        var text = new StringBuilder(Math.toIntExact(length.get(ValueLayout.JAVA_LONG, 0)) * 2);
        for (var i = 0L; i < length.get(ValueLayout.JAVA_LONG, 0); i++) {
            var codePoint = buffer.get(ValueLayout.JAVA_INT, i * Integer.BYTES);
            text.appendCodePoint(Character.isValidCodePoint(codePoint) ? codePoint : 0xFFFD);
        }
        return new CellGrapheme(text.toString(), false);
    }

    private String cellHyperlink(Selection.ScreenPoint point, Arena arena) {
        var gridRef = gridRef(point, arena);
        return gridRef == null ? null : hyperlinkUri(gridRef, arena);
    }

    private int rowSemanticPrompt(int row, Arena arena) {
        var gridRef = gridRef(new Selection.ScreenPoint(0, row), arena);
        if (gridRef == null) {
            return ghostty_vt_h.GHOSTTY_ROW_SEMANTIC_NONE();
        }

        var nativeRow = arena.allocate(ValueLayout.JAVA_LONG);
        if (ghostty_vt_h.ghostty_grid_ref_row(gridRef, nativeRow) != GHOSTTY_SUCCESS) {
            return ghostty_vt_h.GHOSTTY_ROW_SEMANTIC_NONE();
        }

        var semanticPrompt = arena.allocate(ValueLayout.JAVA_INT);
        requireGhosttySuccess(
                ghostty_vt_h.ghostty_row_get(
                        nativeRow.get(ValueLayout.JAVA_LONG, 0),
                        ghostty_vt_h.GHOSTTY_ROW_DATA_SEMANTIC_PROMPT(),
                        semanticPrompt),
                "ghostty_row_get(semantic_prompt)");
        return semanticPrompt.get(ValueLayout.JAVA_INT, 0);
    }

    private boolean rowWrap(Selection.ScreenPoint point, Arena arena) {
        return rowFlag(point, ghostty_vt_h.GHOSTTY_ROW_DATA_WRAP(), arena);
    }

    private boolean rowWrapContinuation(Selection.ScreenPoint point, Arena arena) {
        return rowFlag(point, ghostty_vt_h.GHOSTTY_ROW_DATA_WRAP_CONTINUATION(), arena);
    }

    private boolean rowFlag(Selection.ScreenPoint point, int flag, Arena arena) {
        var gridRef = gridRef(point, arena);
        if (gridRef == null) {
            return false;
        }

        var row = arena.allocate(ValueLayout.JAVA_LONG);
        if (ghostty_vt_h.ghostty_grid_ref_row(gridRef, row) != GHOSTTY_SUCCESS) {
            return false;
        }

        var out = arena.allocate(ValueLayout.JAVA_BOOLEAN);
        requireGhosttySuccess(ghostty_vt_h.ghostty_row_get(row.get(ValueLayout.JAVA_LONG, 0), flag, out), "ghostty_row_get");
        return out.get(ValueLayout.JAVA_BOOLEAN, 0);
    }

    private String hyperlinkUri(MemorySegment gridRef, Arena arena) {
        var length = arena.allocate(ValueLayout.JAVA_LONG);
        var result = ghostty_vt_h.ghostty_grid_ref_hyperlink_uri(gridRef, MemorySegment.NULL, 0, length);
        if (result == GHOSTTY_SUCCESS && length.get(ValueLayout.JAVA_LONG, 0) == 0) {
            return null;
        }
        if (result != GHOSTTY_SUCCESS && result != ghostty_vt_h.GHOSTTY_OUT_OF_SPACE()) {
            requireGhosttySuccess(result, "ghostty_grid_ref_hyperlink_uri");
        }

        var byteLength = Math.toIntExact(length.get(ValueLayout.JAVA_LONG, 0));
        if (byteLength == 0) {
            return null;
        }

        var buffer = arena.allocate(byteLength);
        requireGhosttySuccess(
                ghostty_vt_h.ghostty_grid_ref_hyperlink_uri(gridRef, buffer, byteLength, length),
                "ghostty_grid_ref_hyperlink_uri");
        return new String(buffer.asSlice(0, byteLength).toArray(ValueLayout.JAVA_BYTE), StandardCharsets.UTF_8);
    }

    private MemorySegment gridRef(Selection.ScreenPoint point, Arena arena) {
        var gridRef = GhosttyGridRef.allocate(arena);
        return writeGridRef(arena, point, gridRef) ? gridRef : null;
    }

    private boolean isSoftWrappedBoundary(
            Selection.ScreenPoint left,
            Selection.ScreenPoint right,
            int columns,
            Arena arena) {
        if (left.y() == right.y()) {
            return Math.abs(left.x() - right.x()) == 1;
        }
        if (left.y() + 1 == right.y() && left.x() == columns - 1 && right.x() == 0) {
            return rowWrap(left, arena);
        }
        if (right.y() + 1 == left.y() && right.x() == columns - 1 && left.x() == 0) {
            return rowWrap(right, arena);
        }
        return false;
    }

    private static Selection.ScreenPoint nearestMappedPoint(List<Selection.ScreenPoint> points, int index, int direction) {
        for (var i = Math.clamp(index, 0, Math.max(0, points.size() - 1)); i >= 0 && i < points.size(); i += direction) {
            var point = points.get(i);
            if (point != null) {
                return point;
            }
        }
        return null;
    }

    private static Selection.ScreenPoint next(Selection.ScreenPoint point, int columns) {
        return point.x() + 1 < columns
                ? new Selection.ScreenPoint(point.x() + 1, point.y())
                : new Selection.ScreenPoint(0, point.y() + 1);
    }

    private static Selection.ScreenPoint previous(Selection.ScreenPoint point, int columns) {
        if (point.x() > 0) {
            return new Selection.ScreenPoint(point.x() - 1, point.y());
        }
        return point.y() > 0
                ? new Selection.ScreenPoint(columns - 1, point.y() - 1)
                : point;
    }

    private static boolean contains(Selection selection, Selection.ScreenPoint point) {
        var normalized = selection.normalized();
        if (normalized.isEmpty()) {
            return false;
        }

        var from = normalized.from();
        var to = normalized.to();
        if (normalized.rectangle()) {
            return point.y() >= from.y()
                    && point.y() <= to.y()
                    && point.x() >= from.x()
                    && point.x() <= to.x();
        }
        if (point.y() < from.y() || point.y() > to.y()) {
            return false;
        }
        if (point.y() == from.y() && point.x() < from.x()) {
            return false;
        }
        return point.y() != to.y() || point.x() <= to.x();
    }

    private static void drawSearchHighlightBackground(
            GraphicsContext graphics,
            double x,
            double y,
            TerminalView.FontMetrics metrics,
            TerminalTheme theme,
            boolean selected) {
        var width = metrics.cellWidthPx();
        graphics.setFill(selected ? theme.searchCurrentMatchColor() : theme.searchMatchColor());
        graphics.fillRect(x, y, width, metrics.cellHeightPx());
    }

    private static void drawSearchHighlightBorders(
            GraphicsContext graphics,
            double y,
            TerminalView.FontMetrics metrics,
            TerminalTheme theme,
            SearchResult searchResult,
            int selectedSearchMatch,
            int row) {
        var spans = searchResult.rows().get(row);
        if (spans == null) {
            return;
        }
        graphics.setLineWidth(1.0);
        for (var span : spans) {
            var selected = span.matchIndex() == selectedSearchMatch;
            var x = span.fromX() * metrics.cellWidthPx();
            var width = (span.toX() - span.fromX() + 1) * metrics.cellWidthPx();
            graphics.setStroke(selected ? theme.searchCurrentMatchBorderColor() : theme.searchMatchBorderColor());
            graphics.strokeRect(x + 0.5, y + 0.5, width, metrics.cellHeightPx());
        }
    }

    private static void drawBlockElement(
            GraphicsContext graphics,
            int codePoint,
            double x,
            double y,
            TerminalView.FontMetrics metrics,
            Color color) {
        switch (codePoint) {
            case 0x2580 ->
                drawUpperBlock(graphics, x, y, metrics, 0.5);
            case 0x2581 ->
                drawLowerBlock(graphics, x, y, metrics, 0.125);
            case 0x2582 ->
                drawLowerBlock(graphics, x, y, metrics, 0.25);
            case 0x2583 ->
                drawLowerBlock(graphics, x, y, metrics, 0.375);
            case 0x2584 ->
                drawLowerBlock(graphics, x, y, metrics, 0.5);
            case 0x2585 ->
                drawLowerBlock(graphics, x, y, metrics, 0.625);
            case 0x2586 ->
                drawLowerBlock(graphics, x, y, metrics, 0.75);
            case 0x2587 ->
                drawLowerBlock(graphics, x, y, metrics, 0.875);
            case 0x2588 ->
                drawFullBlock(graphics, x, y, metrics);
            case 0x2589 ->
                drawLeftBlock(graphics, x, y, metrics, 0.875);
            case 0x258A ->
                drawLeftBlock(graphics, x, y, metrics, 0.75);
            case 0x258B ->
                drawLeftBlock(graphics, x, y, metrics, 0.625);
            case 0x258C ->
                drawLeftBlock(graphics, x, y, metrics, 0.5);
            case 0x258D ->
                drawLeftBlock(graphics, x, y, metrics, 0.375);
            case 0x258E ->
                drawLeftBlock(graphics, x, y, metrics, 0.25);
            case 0x258F ->
                drawLeftBlock(graphics, x, y, metrics, 0.125);
            case 0x2590 ->
                drawRightBlock(graphics, x, y, metrics, 0.5);
            case 0x2591 ->
                drawShadeBlock(graphics, x, y, metrics, color, 0.25);
            case 0x2592 ->
                drawShadeBlock(graphics, x, y, metrics, color, 0.5);
            case 0x2593 ->
                drawShadeBlock(graphics, x, y, metrics, color, 0.75);
            case 0x2594 ->
                drawUpperBlock(graphics, x, y, metrics, 0.125);
            case 0x2595 ->
                drawRightBlock(graphics, x, y, metrics, 0.125);
            case 0x2596 ->
                drawQuadrants(graphics, x, y, metrics, true, false, false, false);
            case 0x2597 ->
                drawQuadrants(graphics, x, y, metrics, false, true, false, false);
            case 0x2598 ->
                drawQuadrants(graphics, x, y, metrics, false, false, true, false);
            case 0x2599 ->
                drawQuadrants(graphics, x, y, metrics, true, true, true, false);
            case 0x259A ->
                drawQuadrants(graphics, x, y, metrics, false, true, true, false);
            case 0x259B ->
                drawQuadrants(graphics, x, y, metrics, true, false, true, true);
            case 0x259C ->
                drawQuadrants(graphics, x, y, metrics, false, true, true, true);
            case 0x259D ->
                drawQuadrants(graphics, x, y, metrics, false, false, false, true);
            case 0x259E ->
                drawQuadrants(graphics, x, y, metrics, true, false, false, true);
            case 0x259F ->
                drawQuadrants(graphics, x, y, metrics, true, true, false, true);
            default ->
                throw new IllegalArgumentException("Expected block element codepoint: " + codePoint);
        }
    }

    private static void drawUpperBlock(GraphicsContext graphics, double x, double y, TerminalView.FontMetrics metrics, double fraction) {
        graphics.fillRect(x, y, metrics.cellWidthPx(), blockSize(metrics.cellHeightPx(), fraction));
    }

    private static void drawLowerBlock(GraphicsContext graphics, double x, double y, TerminalView.FontMetrics metrics, double fraction) {
        var height = blockSize(metrics.cellHeightPx(), fraction);
        graphics.fillRect(x, y + metrics.cellHeightPx() - height, metrics.cellWidthPx(), height);
    }

    private static void drawLeftBlock(GraphicsContext graphics, double x, double y, TerminalView.FontMetrics metrics, double fraction) {
        graphics.fillRect(x, y, blockSize(metrics.cellWidthPx(), fraction), metrics.cellHeightPx());
    }

    private static void drawRightBlock(GraphicsContext graphics, double x, double y, TerminalView.FontMetrics metrics, double fraction) {
        var width = blockSize(metrics.cellWidthPx(), fraction);
        graphics.fillRect(x + metrics.cellWidthPx() - width, y, width, metrics.cellHeightPx());
    }

    private static void drawFullBlock(GraphicsContext graphics, double x, double y, TerminalView.FontMetrics metrics) {
        graphics.fillRect(x, y, metrics.cellWidthPx(), metrics.cellHeightPx());
    }

    private static void drawShadeBlock(
            GraphicsContext graphics,
            double x,
            double y,
            TerminalView.FontMetrics metrics,
            Color color,
            double opacity) {
        graphics.setFill(color.deriveColor(0, 1, 1, color.getOpacity() * opacity));
        graphics.fillRect(x, y, metrics.cellWidthPx(), metrics.cellHeightPx());
    }

    private static void drawQuadrants(
            GraphicsContext graphics,
            double x,
            double y,
            TerminalView.FontMetrics metrics,
            boolean bottomLeft,
            boolean bottomRight,
            boolean topLeft,
            boolean topRight) {
        var leftWidth = metrics.cellWidthPx() - blockSize(metrics.cellWidthPx(), 0.5);
        var rightWidth = blockSize(metrics.cellWidthPx(), 0.5);
        var topHeight = metrics.cellHeightPx() - blockSize(metrics.cellHeightPx(), 0.5);
        var bottomHeight = blockSize(metrics.cellHeightPx(), 0.5);
        var rightX = x + leftWidth;
        var bottomY = y + topHeight;
        if (topLeft) {
            graphics.fillRect(x, y, leftWidth, topHeight);
        }
        if (topRight) {
            graphics.fillRect(rightX, y, rightWidth, topHeight);
        }
        if (bottomLeft) {
            graphics.fillRect(x, bottomY, leftWidth, bottomHeight);
        }
        if (bottomRight) {
            graphics.fillRect(rightX, bottomY, rightWidth, bottomHeight);
        }
    }

    private static int blockSize(int cellSize, double fraction) {
        return Math.max(1, (int) Math.round(cellSize * fraction));
    }

    private void drawTextDecorations(
            GraphicsContext graphics,
            double x,
            double y,
            TerminalView.FontMetrics metrics,
            MemorySegment style,
            short flags,
            boolean selected,
            Color baseTextColor,
            Color textColor,
            TerminalTheme theme,
            double faintFactor) {
        var underline = (flags & ghostty_vt_h.GHOSTTY_STYLE_UNDERLINE_MASK()) >>> ghostty_vt_h.GHOSTTY_STYLE_UNDERLINE_SHIFT();
        graphics.setLineWidth(1.0);
        graphics.setLineDashes(null);
        if (underline != ghostty_vt_h.GHOSTTY_SGR_UNDERLINE_NONE()) {
            var underlineBaseColor = selected
                    ? theme.selectionText()
                    : decorationColor(GhosttyStyle.underline_color(style), baseTextColor, theme);
            graphics.setStroke(applyOpacity(underlineBaseColor, faintFactor));
            drawUnderline(graphics, x, y + metrics.cellHeightPx() - 2.5, metrics.cellWidthPx(), underline);
        }
        graphics.setStroke(textColor);
        if ((flags & ghostty_vt_h.GHOSTTY_STYLE_FLAG_STRIKETHROUGH()) != 0) {
            var strikeY = y + Math.round(metrics.cellHeightPx() * 0.55);
            graphics.strokeLine(x, strikeY, x + metrics.cellWidthPx(), strikeY);
        }
        if ((flags & ghostty_vt_h.GHOSTTY_STYLE_FLAG_OVERLINE()) != 0) {
            graphics.strokeLine(x, y + 1.5, x + metrics.cellWidthPx(), y + 1.5);
        }
        graphics.setLineWidth(1.0);
        graphics.setLineDashes(null);
    }

    private static void drawUnderline(GraphicsContext graphics, double x, double y, double width, int underline) {
        if (underline == ghostty_vt_h.GHOSTTY_SGR_UNDERLINE_DOUBLE()) {
            graphics.strokeLine(x, y, x + width, y);
            graphics.strokeLine(x, y + 2, x + width, y + 2);
            return;
        }
        if (underline == ghostty_vt_h.GHOSTTY_SGR_UNDERLINE_CURLY()) {
            var points = Math.max(8, (int) Math.ceil(width) + 1);
            var xs = new double[points];
            var ys = new double[points];
            for (var i = 0; i < points; i++) {
                var progress = points == 1 ? 0.0 : i / (double) (points - 1);
                xs[i] = x + width * progress;
                ys[i] = y + 0.5 + Math.sin(progress * Math.PI * 4.0) * 1.0;
            }
            graphics.strokePolyline(xs, ys, points);
            return;
        }
        if (underline == ghostty_vt_h.GHOSTTY_SGR_UNDERLINE_DOTTED()) {
            graphics.setFill(graphics.getStroke());
            var dotY = Math.round(y);
            var spacing = 3.0;
            var phase = 1.0;
            var endX = x + width - 1;
            for (var dotX = Math.ceil((x - phase) / spacing) * spacing + phase; dotX <= endX; dotX += spacing) {
                graphics.fillRect(dotX, dotY, 1, 1);
            }
            return;
        }
        if (underline == ghostty_vt_h.GHOSTTY_SGR_UNDERLINE_DASHED()) {
            graphics.setLineDashes(4.0, 3.0);
            graphics.strokeLine(x, y, x + width, y);
            graphics.setLineDashes(null);
            return;
        }
        graphics.strokeLine(x, y, x + width, y);
    }

    private static Color applyOpacity(Color color, double factor) {
        if (factor >= 1.0) {
            return color;
        }

        return color.deriveColor(0, 1, 1, color.getOpacity() * factor);
    }

    record MatchedLinkMatcher(int index, TerminalLinkMatcher link, MatchResult match, Selection selection) {

    }

    record LogicalLine(String text, List<Selection.ScreenPoint> points) {

        private static final LogicalLine EMPTY = new LogicalLine("", List.of());

        static LogicalLine empty() {
            return EMPTY;
        }

        Selection selection(int start, int end) {
            if (start >= end || points.isEmpty()) {
                return Selection.empty();
            }

            var from = nearestMappedPoint(points, start, 1);
            var to = nearestMappedPoint(points, end - 1, -1);
            return from == null || to == null ? Selection.empty() : Selection.linear(from, to);
        }
    }

    record SearchResult(List<Selection> matches, Map<Integer, List<SearchSpan>> rows) {

        private static final SearchResult EMPTY = new SearchResult(List.of(), Map.of());

        static SearchResult empty() {
            return EMPTY;
        }

        static SearchResult append(SearchResult result, List<Selection> matches, int columns) {
            if (matches.isEmpty()) {
                return result;
            }

            var allMatches = result.matches instanceof ArrayList<Selection> mutableMatches
                    ? mutableMatches
                    : new ArrayList<>(result.matches);
            var rows = result.rows instanceof HashMap<Integer, List<SearchSpan>> mutableRows
                    ? mutableRows
                    : new HashMap<>(result.rows);
            var firstMatchIndex = allMatches.size();
            allMatches.addAll(matches);
            appendRows(rows, matches, firstMatchIndex, columns);
            return new SearchResult(allMatches, rows);
        }

        private static void appendRows(
                Map<Integer, List<SearchSpan>> rows,
                List<Selection> matches,
                int firstMatchIndex,
                int columns) {
            for (var i = 0; i < matches.size(); i++) {
                var normalized = matches.get(i).normalized();
                var matchIndex = firstMatchIndex + i;
                for (var y = normalized.from().y(); y <= normalized.to().y(); y++) {
                    var fromX = y == normalized.from().y() ? normalized.from().x() : 0;
                    var toX = y == normalized.to().y() ? normalized.to().x() : Math.max(0, columns - 1);
                    rows.computeIfAbsent(y, _ -> new ArrayList<>()).add(new SearchSpan(fromX, toX, matchIndex));
                }
            }
        }

        private int matchIndex(Selection.ScreenPoint point) {
            var spans = rows.get(point.y());
            if (spans == null) {
                return -1;
            }
            for (var span : spans) {
                if (point.x() >= span.fromX() && point.x() <= span.toX()) {
                    return span.matchIndex();
                }
            }
            return -1;
        }

    }

    private record SearchSpan(int fromX, int toX, int matchIndex) {

    }

    private record CachedLinks(int viewportTop, int viewportBottom, SearchResult result) {

    }

    private record CellGrapheme(String text, boolean spacerCell) {

        private static CellGrapheme empty() {
            return new CellGrapheme("", false);
        }

        private static CellGrapheme spacer() {
            return new CellGrapheme("", true);
        }

    }

    private Color decorationColor(MemorySegment color, Color fallback, TerminalTheme theme) {
        var tag = GhosttyStyleColor.tag(color);
        if (tag == ghostty_vt_h.GHOSTTY_STYLE_COLOR_RGB()) {
            return toFxColor(GhosttyStyleColorValue.rgb(GhosttyStyleColor.value(color)));
        }
        if (tag == ghostty_vt_h.GHOSTTY_STYLE_COLOR_PALETTE()) {
            var index = Byte.toUnsignedInt(GhosttyStyleColorValue.palette(GhosttyStyleColor.value(color)));
            var palette = theme.palette();
            return index < palette.size() ? palette.get(index) : builtInPalette.get(index);
        }
        return fallback;
    }

    private void renderPreedit(
            GraphicsContext graphics,
            TerminalView.FontMetrics metrics,
            KeyInput.Preedit preedit,
            MemorySegment cursor,
            TerminalTheme theme) {
        if (cursor == null || preedit.text().isEmpty()) {
            return;
        }

        var codePointCount = preedit.text().codePointCount(0, preedit.text().length());
        var x = Short.toUnsignedInt(GhosttyRenderStateCursor.viewport_x(cursor)) * (double) metrics.cellWidthPx();
        var y = (Short.toUnsignedInt(GhosttyRenderStateCursor.viewport_y(cursor)) - scrollOffsetRows) * metrics.cellHeightPx();
        graphics.setFont(metrics.regular());
        graphics.setFill(theme.foreground());
        graphics.fillText(preedit.text(), x, y + metrics.baselineOffsetPx());
        graphics.setStroke(theme.foreground());
        for (var i = 0; i < codePointCount; i++) {
            var cellX = x + i * (double) metrics.cellWidthPx();
            graphics.strokeLine(
                    cellX,
                    y + metrics.cellHeightPx() - 1,
                    cellX + metrics.cellWidthPx(),
                    y + metrics.cellHeightPx() - 1);
        }
        var caret = Math.clamp(preedit.caretPosition(), 0, codePointCount);
        var caretX = x + caret * (double) metrics.cellWidthPx();
        graphics.strokeLine(caretX, y + 2, caretX, y + metrics.cellHeightPx() - 2);
    }

    private void renderCursor(
            GraphicsContext graphics,
            TerminalView.FontMetrics metrics,
            MemorySegment colors,
            boolean focused,
            TerminalTheme theme,
            boolean blinkVisible,
            MemorySegment cursor,
            String cursorText,
            boolean cursorBold,
            boolean cursorItalic) {
        if (cursor == null) {
            return;
        }
        if (focused && GhosttyRenderStateCursor.blinking(cursor) && !blinkVisible) {
            return;
        }

        var cursorColor = GhosttyRenderStateColors.cursor_has_value(colors)
                ? toFxColor(GhosttyRenderStateColors.cursor(colors))
                : theme.cursorColor();
        var cursorPixelX = Short.toUnsignedInt(GhosttyRenderStateCursor.viewport_x(cursor)) * (double) metrics.cellWidthPx();
        var cursorPixelY = (Short.toUnsignedInt(GhosttyRenderStateCursor.viewport_y(cursor)) - scrollOffsetRows) * metrics.cellHeightPx();
        var cursorWidth = metrics.cellWidthPx();
        var cursorHeight = metrics.cellHeightPx();
        var cursorStyle = focused
                ? GhosttyRenderStateCursor.visual_style(cursor)
                : CURSOR_STYLE_BLOCK_HOLLOW;

        switch (cursorStyle) {
            case CURSOR_STYLE_BAR -> {
                graphics.setFill(cursorColor);
                graphics.fillRect(cursorPixelX, cursorPixelY, Math.max(1, Math.ceil(cursorWidth / 6.0)), cursorHeight);
            }
            case CURSOR_STYLE_UNDERLINE -> {
                graphics.setFill(cursorColor);
                graphics.fillRect(
                        cursorPixelX,
                        cursorPixelY + cursorHeight - Math.max(1, cursorHeight / 8.0),
                        cursorWidth,
                        Math.max(1, cursorHeight / 8.0));
            }
            case CURSOR_STYLE_BLOCK_HOLLOW -> {
                graphics.setStroke(cursorColor);
                graphics.strokeRect(
                        cursorPixelX + 0.5,
                        cursorPixelY + 0.5,
                        Math.max(0, cursorWidth - 1),
                        Math.max(0, cursorHeight - 1));
            }
            default -> {
                graphics.setFill(cursorColor.deriveColor(0, 1, 1, BLOCK_CURSOR_ALPHA));
                graphics.fillRect(cursorPixelX, cursorPixelY, cursorWidth, cursorHeight);
                if (!cursorText.isEmpty()) {
                    graphics.setFill(theme.cursorText());
                    graphics.setFont(metrics.forStyle(cursorBold, cursorItalic));
                    graphics.fillText(cursorText, cursorPixelX, cursorPixelY + metrics.baselineOffsetPx());
                }
            }
        }
    }

    private void updateRenderState() {
        if (renderHeld) {
            return;
        }
        requireGhosttySuccess(
                ghostty_vt_h.ghostty_render_state_update(renderState, terminal),
                "ghostty_render_state_update");
        GhosttyRenderStateCursor.size(cursorSnapshot, GhosttyRenderStateCursor.sizeof());
        requireGhosttySuccess(
                ghostty_vt_h.ghostty_render_state_get(renderState, ghostty_vt_h.GHOSTTY_RENDER_STATE_DATA_CURSOR(), cursorSnapshot),
                "ghostty_render_state_get(cursor)");
        if (GhosttyRenderStateCursor.visible(cursorSnapshot) && !GhosttyRenderStateCursor.viewport_has_value(cursorSnapshot)) {
            // Native cursor coordinates exclude overscan. Capture them at the same VT boundary as the rows.
            try (var arena = Arena.ofConfined()) {
                var x = arena.allocate(ValueLayout.JAVA_SHORT);
                var y = arena.allocate(ValueLayout.JAVA_SHORT);
                var scrollbar = GhosttyTerminalScrollbar.allocate(arena);
                requireGhosttySuccess(
                        ghostty_vt_h.ghostty_terminal_get(terminal, ghostty_vt_h.GHOSTTY_TERMINAL_DATA_CURSOR_X(), x),
                        "ghostty_terminal_get(cursor_x)");
                requireGhosttySuccess(
                        ghostty_vt_h.ghostty_terminal_get(terminal, ghostty_vt_h.GHOSTTY_TERMINAL_DATA_CURSOR_Y(), y),
                        "ghostty_terminal_get(cursor_y)");
                requireGhosttySuccess(
                        ghostty_vt_h.ghostty_terminal_get(terminal, ghostty_vt_h.GHOSTTY_TERMINAL_DATA_SCROLLBAR(), scrollbar),
                        "ghostty_terminal_get(scrollbar)");
                var viewportY = Short.toUnsignedInt(y.get(ValueLayout.JAVA_SHORT, 0))
                        + GhosttyTerminalScrollbar.total(scrollbar) - GhosttyTerminalScrollbar.len(scrollbar) - GhosttyTerminalScrollbar.offset(scrollbar);
                if (viewportY >= size.rows() && viewportY < size.rows() + 2L) {
                    GhosttyRenderStateCursor.viewport_x(cursorSnapshot, x.get(ValueLayout.JAVA_SHORT, 0));
                    GhosttyRenderStateCursor.viewport_y(cursorSnapshot, (short) viewportY);
                    GhosttyRenderStateCursor.wide_tail(cursorSnapshot, false);
                    GhosttyRenderStateCursor.viewport_has_value(cursorSnapshot, true);
                }
            }
        }
        if (scrollOffsetRows != 0) {
            try (var arena = Arena.ofConfined()) {
                var overscan = GhosttyRenderStateOverscan.allocate(arena);
                requireGhosttySuccess(
                        ghostty_vt_h.ghostty_render_state_get(renderState, ghostty_vt_h.GHOSTTY_RENDER_STATE_DATA_OVERSCAN(), overscan),
                        "ghostty_render_state_get(overscan)");
                if (GhosttyRenderStateOverscan.below(overscan) == 0 || alternateScreenActive()) {
                    scrollOffsetRows = 0;
                }
            }
        }
    }

    private MemorySegment renderStateCursor(TerminalView.FontMetrics metrics, double height) {
        if (!GhosttyRenderStateCursor.visible(cursorSnapshot)
                || !GhosttyRenderStateCursor.viewport_has_value(cursorSnapshot)
                || (Short.toUnsignedInt(GhosttyRenderStateCursor.viewport_y(cursorSnapshot)) - scrollOffsetRows) * metrics.cellHeightPx() >= height) {
            return null;
        }

        return cursorSnapshot;
    }

    private static MemorySegment newAddress(Arena arena, String operation, Allocator allocator) {
        var pointer = arena.allocate(ValueLayout.ADDRESS);
        requireGhosttySuccess(allocator.allocate(MemorySegment.NULL, pointer), operation);
        return pointer.get(ValueLayout.ADDRESS, 0);
    }

    private static Color toFxColor(MemorySegment color) {
        return Color.rgb(
                Byte.toUnsignedInt(GhosttyColorRgb.r(color)),
                Byte.toUnsignedInt(GhosttyColorRgb.g(color)),
                Byte.toUnsignedInt(GhosttyColorRgb.b(color)));
    }

    private static MemorySegment toNativeColor(Color color, SegmentAllocator allocator) {
        var result = GhosttyColorRgb.allocate(allocator);
        GhosttyColorRgb.r(result, toNativeColorChannel(color.getRed()));
        GhosttyColorRgb.g(result, toNativeColorChannel(color.getGreen()));
        GhosttyColorRgb.b(result, toNativeColorChannel(color.getBlue()));
        return result;
    }

    private MemorySegment nativePalette(TerminalTheme theme, Arena arena) {
        var result = GhosttyColorRgb.allocateArray(PALETTE_SIZE, arena);
        var palette = theme.palette();
        for (var i = 0; i < PALETTE_SIZE; i++) {
            var color = i < palette.size() ? palette.get(i) : builtInPalette.get(i);
            MemorySegment.copy(
                    toNativeColor(color, arena),
                    0,
                    GhosttyColorRgb.asSlice(result, i),
                    0,
                    GhosttyColorRgb.sizeof());
        }
        return result;
    }

    private static byte toNativeColorChannel(double value) {
        return (byte) Math.clamp((int) Math.round(value * 255), 0, 255);
    }

    private static void requireGhosttySuccess(int result, String operation) {
        if (result != GHOSTTY_SUCCESS) {
            throw new IllegalStateException(operation + " failed with result=" + result);
        }
    }

    @FunctionalInterface
    private interface Allocator {

        int allocate(MemorySegment allocator, MemorySegment out);
    }

    record ScrollbarInfo(
            long total,
            long visible,
            long offset,
            double gutterLeft,
            double height,
            double thumbY,
            double thumbHeight) {

        boolean scrollable() {
            return total > visible && visible > 0 && height > 0;
        }

        long scrollableRows() {
            return Math.max(0, total - visible);
        }

        double movableHeight() {
            return Math.max(0, height - thumbHeight);
        }

        boolean containsThumb(double y) {
            return thumbHeight > 0 && y >= thumbY && y <= thumbY + thumbHeight;
        }

        double thumbGrabRatio(double y) {
            if (thumbHeight <= 0) {
                return 0;
            }
            return Math.clamp((y - thumbY) / thumbHeight, 0.0, 1.0);
        }

        long targetOffsetForTrackPress(double y) {
            if (!scrollable()) {
                return offset;
            }

            var movableHeight = movableHeight();
            if (movableHeight == 0) {
                return 0;
            }

            var thumbTop = Math.clamp(y - thumbHeight / 2.0, 0.0, movableHeight);
            return (long) ((thumbTop / movableHeight) * scrollableRows());
        }

        long targetOffsetForDrag(double y, double thumbGrabRatio) {
            if (!scrollable()) {
                return offset;
            }

            var movableHeight = movableHeight();
            if (movableHeight == 0) {
                return 0;
            }

            var grabOffset = Math.clamp(thumbGrabRatio, 0.0, 1.0) * thumbHeight;
            var thumbTop = Math.clamp(y - grabOffset, 0.0, movableHeight);
            return (long) ((thumbTop / movableHeight) * scrollableRows());
        }

        double thumbX() {
            return gutterLeft + TerminalView.SCROLLBAR_MARGIN_PX;
        }
    }

    enum MouseButton {
        UNKNOWN(ghostty_vt_h.GHOSTTY_MOUSE_BUTTON_UNKNOWN()),
        LEFT(ghostty_vt_h.GHOSTTY_MOUSE_BUTTON_LEFT()),
        RIGHT(ghostty_vt_h.GHOSTTY_MOUSE_BUTTON_RIGHT()),
        MIDDLE(ghostty_vt_h.GHOSTTY_MOUSE_BUTTON_MIDDLE());

        private final int ghosttyButton;

        MouseButton(int ghosttyButton) {
            this.ghosttyButton = ghosttyButton;
        }

        int ghosttyButton() {
            return ghosttyButton;
        }
    }

    enum SelectionAutoscroll {
        NONE,
        UP,
        DOWN
    }

    record BlinkState(boolean cursor, boolean text) {

        static BlinkState none() {
            return new BlinkState(false, false);
        }

    }

    private static final class ImageQuery {
        private final Arena arena;
        private final MemorySegment keys;
        private final MemorySegment values;
        private int count;

        ImageQuery(Arena arena, int capacity) {
            this.arena = arena;
            keys = arena.allocate(ValueLayout.JAVA_INT, capacity);
            values = arena.allocate(ValueLayout.ADDRESS, capacity);
        }

        MemorySegment field(int key) {
            return field(key, ValueLayout.JAVA_INT);
        }

        MemorySegment field(int key, MemoryLayout layout) {
            var value = arena.allocate(layout);
            keys.setAtIndex(ValueLayout.JAVA_INT, count, key);
            values.setAtIndex(ValueLayout.ADDRESS, count, value);
            count++;
            return value;
        }
    }

    private static final class KittyImage {
        private final PixelBuffer<IntBuffer> pixels;
        private final WritableImage image;
        private long generation;

        private KittyImage(long generation, int width, int height, int[] argb) {
            this.generation = generation;
            pixels = new PixelBuffer<>(width, height, IntBuffer.wrap(argb), PixelFormat.getIntArgbPreInstance());
            image = new WritableImage(pixels);
        }
    }

    private record KittyPlacement(
            int imageId,
            int layer,
            int z,
            int column,
            int row,
            double offsetX,
            double offsetY,
            double width,
            double height,
            double sourceX,
            double sourceY,
            double sourceWidth,
            double sourceHeight,
            Image image) {

    }

    record CellHit(
            Selection.ScreenPoint screenPoint,
            int viewportX,
            int viewportY,
            double cellOffsetX,
            boolean hasText,
            String hyperlinkUri) {

    }

    record Size(int columns, int rows, int widthPx, int heightPx) {

    }
}
