package com.getpcpanel.iconextract;

import com.getpcpanel.util.image.ArgbImage;
import java.io.File;

import com.getpcpanel.platform.LinuxBuild;

import jakarta.enterprise.context.ApplicationScoped;

@ApplicationScoped
@LinuxBuild
public class IconServiceLinux implements IIconService {
    @Override
    public ArgbImage getIconForFile(int width, int height, File file) {
        return null;
    }
}

