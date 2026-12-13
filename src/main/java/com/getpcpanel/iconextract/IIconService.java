package com.getpcpanel.iconextract;

import com.getpcpanel.util.image.ArgbImage;
import java.io.File;

import jakarta.annotation.Nullable;

public interface IIconService {
    @Nullable
    ArgbImage getIconForFile(int width, int height, File file);
}
