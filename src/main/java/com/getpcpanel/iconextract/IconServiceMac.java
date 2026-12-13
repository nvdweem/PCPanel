package com.getpcpanel.iconextract;

import com.getpcpanel.util.image.ArgbImage;
import java.io.File;

import com.getpcpanel.platform.MacBuild;

import jakarta.enterprise.context.ApplicationScoped;
import lombok.extern.log4j.Log4j2;

/**
 * macOS icon service: macOS runs without per-application icons. Returning {@code null} makes every caller
 * (overlay, process picker, REST {@code /api/icons}) fall back to its default-icon path.
 */
@Log4j2
@ApplicationScoped
@MacBuild
public class IconServiceMac implements IIconService {
    @Override
    public ArgbImage getIconForFile(int width, int height, File file) {
        return null;
    }
}
