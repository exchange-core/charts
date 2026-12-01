/*
 * Copyright 2026 Maksim Zheravin
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package exchange.core2.charts;

import java.awt.Font;
import java.awt.FontFormatException;
import java.io.IOException;
import java.io.InputStream;

/** The embedded font makes chart typography independent of installed system fonts. */
final class ChartFonts {
    private static final Font SEMIBOLD = load();

    private ChartFonts() { }

    static Font at(float size) {
        return SEMIBOLD.deriveFont(size);
    }

    private static Font load() {
        try (InputStream input = ChartFonts.class.getResourceAsStream("fonts/IBMPlexSans-SemiBold.ttf")) {
            if (input == null) {
                throw new IllegalStateException("Embedded IBM Plex Sans font is missing");
            }
            return Font.createFont(Font.TRUETYPE_FONT, input);
        } catch (IOException | FontFormatException e) {
            throw new IllegalStateException("Cannot load embedded IBM Plex Sans font", e);
        }
    }
}
