package io.github.matucup.ba.table;

import io.github.matucup.ba.vision.Grid;
import java.util.List;

/**
 * Tabel pada satu halaman sebelum ditafsirkan.
 *
 * @param cells isi tiap sel, seurutan dengan {@code grid.slots}
 */
public record RawTable(int page, Grid grid, List<Cell> cells) {}
