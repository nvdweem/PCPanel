package com.getpcpanel.iconextract;

import com.getpcpanel.util.image.ArgbImage;
import java.io.File;

import com.getpcpanel.platform.WindowsBuild;

import jakarta.enterprise.context.ApplicationScoped;

@ApplicationScoped
@WindowsBuild
public class IconServiceWindows implements IIconService {
    @Override
    public ArgbImage getIconForFile(int width, int height, File file) {
        return JIconExtract.getIconForFile(width, height, file);
    }
}

