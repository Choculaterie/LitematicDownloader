package com.choculaterie.gui.widget;

import com.choculaterie.util.ScaledImageCache;
import com.choculaterie.vanilib.gui.widget.ConfirmPopup;
import com.choculaterie.vanilib.gui.widget.CustomButton;
import com.choculaterie.vanilib.gui.widget.DropdownWidget;
import com.choculaterie.vanilib.gui.widget.ImageViewerWidget;
import com.choculaterie.vanilib.gui.widget.LoadingSpinner;
import com.choculaterie.vanilib.gui.widget.ScrollBar;

import com.choculaterie.vanilib.gui.theme.ButtonStyle;
import com.choculaterie.vanilib.gui.theme.UIDraw;
import com.choculaterie.vanilib.gui.theme.UIIcon;
import com.choculaterie.vanilib.gui.theme.UITheme;
import com.choculaterie.config.DownloadSettings;
import com.choculaterie.models.MinemevFileInfo;
import com.choculaterie.models.MinemevPostDetailInfo;
import com.choculaterie.models.MinemevPostInfo;
import com.choculaterie.network.MinemevNetworkManager;
import com.choculaterie.plugin.PluginRegistry;
import com.choculaterie.plugin.PluginSource;
import com.choculaterie.vanilib.util.HtmlText;
import com.choculaterie.util.SafeFileName;
import com.choculaterie.util.SchematicConverter;
import net.minecraft.client.Minecraft;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Renderable;
import net.minecraft.client.gui.components.events.GuiEventListener;
import com.mojang.blaze3d.platform.NativeImage;
import com.choculaterie.vanilib.util.ImageTextures;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import com.mojang.blaze3d.Blaze3D;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.net.URI;
import javax.imageio.ImageIO;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CompletableFuture;
import com.mojang.blaze3d.platform.InputConstants;

public class PostDetailPanel implements Renderable, GuiEventListener {
    private static final int TAG_BG_COLOR = UITheme.Colors.BUTTON_BG;

    private static final int MAX_IMAGE_SIZE = 200;
    private static final int MIN_IMAGE_SIZE = 80;

    private int x;
    private int y;
    private int width;
    private int height;

    private MinemevPostInfo postInfo;
    private MinemevPostDetailInfo postDetail;
    private String descriptionSource;
    private Component descriptionComponent;
    private boolean isLoadingDetails = false;
    private boolean isLoadingImage = false;

    private String[] imageUrls;
    private int currentImageIndex = 0;
    private Identifier currentImageTexture;
    private final Map<String, Identifier> imageCache = new ConcurrentHashMap<>();
    private String loadingImageUrl = null;
    private int originalImageWidth = 0;
    private int originalImageHeight = 0;
    private final Map<String, int[]> imageDimensionsCache = new ConcurrentHashMap<>();

    private final Minecraft client;
    private double scrollOffset = 0;
    private int contentHeight = 0;

    private final LoadingSpinner imageLoadingSpinner;

    private CustomButton prevImageButton;
    private CustomButton nextImageButton;

    private ScrollBar scrollBar;

    private CustomButton downloadButton;
    private DropdownWidget schematicDropdown;
    private MinemevFileInfo[] availableFiles;
    private boolean isLoadingFiles = false;
    private boolean isDownloading = false;
    private int downloadGeneration = 0;
    private boolean directDownload = false;
    private String downloadStatus = "";

    private ImageViewerWidget imageViewer;
    private static final ScaledImageCache SCALED_IMAGES = new ScaledImageCache();
    private boolean viewerWaitingForImage = false;
    private static final int VIEWER_NAV_AREA = 40;

    private CustomButton redirectLinkButton;
    private ConfirmPopup confirmPopup;

    public PostDetailPanel(int x, int y, int width, int height) {
        this.x = x;
        this.y = y;
        this.width = width;
        this.height = height;
        this.client = Minecraft.getInstance();
        this.imageLoadingSpinner = new LoadingSpinner(0, 0);
        this.scrollBar = createScrollBar();
        this.schematicDropdown = new DropdownWidget(x, y, width,
                this::onSchematicSelected);
    }

    private static final int PAD = UITheme.Dimensions.PADDING;
    private static final int CONTROL_H = UITheme.Dimensions.BUTTON_HEIGHT;

    private int boxBottom() {
        return y + height - CONTROL_H - PAD;
    }

    private int contentTop() {
        return y + 1;
    }

    private int contentBottom() {
        return boxBottom() - 1;
    }

    private int visibleHeight() {
        return Math.max(0, contentBottom() - contentTop());
    }

    private int maxScroll() {
        return Math.max(0, contentHeight - visibleHeight());
    }

    private ScrollBar createScrollBar() {
        return new ScrollBar(x + width - UITheme.Dimensions.SCROLLBAR_WIDTH - 3, contentTop() + 3, visibleHeight() - 6);
    }

    private int imageContainerY() {
        return contentTop() + PAD - (int) scrollOffset;
    }

    public void setDimensions(int x, int y, int width, int height) {
        this.x = x;
        this.y = y;
        this.width = width;
        this.height = height;
        this.scrollBar = createScrollBar();
        if (schematicDropdown != null) {
            schematicDropdown.setPosition(x, y);
            if (schematicDropdown.isOpen()) {
                schematicDropdown.onClose();
            }
        }
    }

    public boolean hasConfirmPopupOpen() {
        return confirmPopup != null;
    }

    public void closeDropdown() {
        if (schematicDropdown != null && schematicDropdown.isOpen()) {
            schematicDropdown.onClose();
        }
    }

    private int getDisplayImageWidth() {
        return width - PAD * 2;
    }

    private int getDisplayImageHeight() {
        return MAX_IMAGE_SIZE;
    }

    private float getImageScale() {
        return Math.min(
                (float) getDisplayImageWidth() / originalImageWidth,
                (float) getDisplayImageHeight() / originalImageHeight);
    }

    private int getActualImageWidth() {
        if (originalImageWidth <= 0 || originalImageHeight <= 0) {
            return getDisplayImageWidth();
        }
        return Math.max(1, Math.round(originalImageWidth * getImageScale()));
    }

    private int getActualImageHeight() {
        if (originalImageWidth <= 0 || originalImageHeight <= 0) {
            return getDisplayImageHeight();
        }
        return Math.max(1, Math.round(originalImageHeight * getImageScale()));
    }

    private boolean isCompactMode() {
        return width < 200;
    }

    private void updateCarouselButtons(int imageNavY) {
        if (imageUrls == null || imageUrls.length <= 1) {
            prevImageButton = null;
            nextImageButton = null;
            return;
        }

        int btnWidth = CONTROL_H;
        int btnHeight = CONTROL_H;
        int btnSpacing = isCompactMode() ? 4 : PAD;

        String indicator = String.format("%d / %d", currentImageIndex + 1, imageUrls.length);
        int indicatorWidth = client.font.width(indicator);
        int indicatorX = x + (width - indicatorWidth) / 2;

        int prevBtnX = indicatorX - btnWidth - btnSpacing;
        int nextBtnX = indicatorX + indicatorWidth + btnSpacing;

        if (prevImageButton == null) {
            prevImageButton = new CustomButton(prevBtnX, imageNavY, btnWidth, btnHeight,
                    Component.literal(""), btn -> previousImage());
            prevImageButton.setIcon(UIIcon.ARROW_LEFT);
        } else {
            prevImageButton.setX(prevBtnX);
            prevImageButton.setY(imageNavY);
            prevImageButton.setWidth(btnWidth);
        }

        if (nextImageButton == null) {
            nextImageButton = new CustomButton(nextBtnX, imageNavY, btnWidth, btnHeight,
                    Component.literal(""), btn -> nextImage());
            nextImageButton.setIcon(UIIcon.ARROW_RIGHT);
        } else {
            nextImageButton.setX(nextBtnX);
            nextImageButton.setY(imageNavY);
            nextImageButton.setWidth(btnWidth);
        }
    }

    public void setPost(MinemevPostInfo post) {
        System.out.println("[PostDetailPanel] setPost called!");
        System.out.println("[PostDetailPanel] Post: " + (post != null ? post.title() : "null"));

        if (post == null) {
            System.out.println("[PostDetailPanel] Post is null, clearing panel");
            clear();
            return;
        }

        if (this.postInfo != null && post.uuid() != null && post.uuid().equals(this.postInfo.uuid())) {
            System.out.println("[PostDetailPanel] Same post already loaded, skipping reload");
            return;
        }

        System.out.println("[PostDetailPanel] Setting post: " + post.title());
        System.out.println("[PostDetailPanel] UUID: " + post.uuid());
        System.out.println("[PostDetailPanel] Vendor: " + post.vendor());

        clearDownloadState();

        this.postInfo = post;
        this.postDetail = null;
        this.isLoadingDetails = true;
        this.currentImageIndex = 0;
        this.currentImageTexture = null;
        this.originalImageWidth = 0;
        this.originalImageHeight = 0;
        this.scrollOffset = 0;

        System.out.println("[PostDetailPanel] Post info set, loading details...");

        String vendor = post.vendor() != null ? post.vendor() : "minemev";
        String uuid = post.uuid();

        if (uuid != null && uuid.contains("/")) {
            String[] parts = uuid.split("/", 2);
            if (parts.length == 2) {
                vendor = parts[0];
                uuid = parts[1];
                System.out.println("[PostDetailPanel] Stripped vendor prefix - vendor: " + vendor + ", uuid: " + uuid);
            }
        }

        if ("LitematicaGen".equalsIgnoreCase(vendor) || "LitematicaShare".equalsIgnoreCase(vendor)) {
            vendor = "redenmc";
            System.out.println("[PostDetailPanel] Overriding vendor to redenmc");
        }

        MinemevNetworkManager.getPostDetails(vendor, uuid)
                .thenAccept(this::handlePostDetailLoaded)
                .exceptionally(throwable -> {
                    if (client != null) {
                        client.execute(() -> {
                            isLoadingDetails = false;
                            System.err.println(
                                    "[PostDetailPanel] Failed to load post details: " + throwable.getMessage());
                            throwable.printStackTrace();
                        });
                    }
                    return null;
                });

        if (post.images() != null && post.images().length > 0) {
            System.out.println("[PostDetailPanel] Found " + post.images().length + " images");
            this.imageUrls = post.images();
            loadImage(imageUrls[0]);
        } else if (post.thumbnailUrl() != null && !post.thumbnailUrl().isEmpty()) {
            System.out.println("[PostDetailPanel] Using thumbnail URL");
            this.imageUrls = new String[] { post.thumbnailUrl() };
            loadImage(post.thumbnailUrl());
        } else {
            System.out.println("[PostDetailPanel] No images available");
            this.imageUrls = new String[0];
        }
    }

    private void handlePostDetailLoaded(MinemevPostDetailInfo detail) {
        if (client != null) {
            client.execute(() -> {
                this.postDetail = detail;
                this.isLoadingDetails = false;

                if (detail.getImages() != null && detail.getImages().length > 0) {
                    this.imageUrls = detail.getImages();
                    if (currentImageIndex >= imageUrls.length) {
                        currentImageIndex = 0;
                    }
                    preloadImages(imageUrls);
                    if (currentImageTexture == null && imageUrls.length > 0) {
                        loadImage(imageUrls[currentImageIndex]);
                    }
                }
            });
        }
    }

    private void preloadImages(String[] urls) {
        for (String url : urls) {
            if (!imageCache.containsKey(url)) {
                new Thread(() -> {
                    try {
                        loadImageAsync(url);
                    } catch (Exception e) {
                        System.err.println("Failed to preload image: " + url);
                    }
                }).start();
            }
        }
    }

    private void loadImage(String imageUrl) {
        if (imageUrl == null || imageUrl.isEmpty()) {
            System.out.println("[IMG] loadImage called with null/empty URL");
            return;
        }

        System.out.println("[IMG] loadImage: " + imageUrl);

        if (imageCache.containsKey(imageUrl)) {
            System.out.println("[IMG] Cache hit, assigning texture");
            currentImageTexture = imageCache.get(imageUrl);
            int[] dims = imageDimensionsCache.get(imageUrl);
            if (dims != null) {
                originalImageWidth = dims[0];
                originalImageHeight = dims[1];
            }
            isLoadingImage = false;
            return;
        }

        isLoadingImage = true;
        loadingImageUrl = imageUrl;
        System.out.println("[IMG] Starting background load thread");

        new Thread(() -> {
            try {
                loadImageAsync(imageUrl);
            } catch (Exception e) {
                System.err.println(
                        "[IMG] Exception in load thread: " + e.getClass().getSimpleName() + ": " + e.getMessage());
                e.printStackTrace();
                if (client != null) {
                    client.execute(() -> {
                        isLoadingImage = false;
                    });
                }
            }
        }).start();
    }

    private void loadImageAsync(String imageUrl) throws Exception {
        if (imageCache.containsKey(imageUrl)) {
            if (client != null) {
                client.execute(() -> {
                    if (imageUrl.equals(loadingImageUrl)) {
                        currentImageTexture = imageCache.get(imageUrl);
                        int[] dims = imageDimensionsCache.get(imageUrl);
                        if (dims != null) {
                            originalImageWidth = dims[0];
                            originalImageHeight = dims[1];
                        }
                        isLoadingImage = false;
                    }
                });
            }
            return;
        }

        String encodedUrl = encodeImageUrl(imageUrl);
        System.out.println("[IMG] Fetching: " + encodedUrl);

        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build();

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(encodedUrl))
                .GET()
                .header("User-Agent", "LitematicDownloader/1.0")
                .build();

        HttpResponse<byte[]> response = httpClient.send(request, HttpResponse.BodyHandlers.ofByteArray());
        System.out.println("[IMG] HTTP status: " + response.statusCode() + ", body size: " + response.body().length);

        if (response.statusCode() != 200) {
            throw new Exception("HTTP error: " + response.statusCode());
        }

        byte[] imageData = response.body();
        System.out.println("[IMG] Raw bytes: " + imageData.length);

        byte[] pngBytes = convertImageToPng(imageData);
        final BufferedImage sourceImage = ImageIO.read(new ByteArrayInputStream(pngBytes));
        NativeImage nativeImage = NativeImage.read(pngBytes);

        int imgWidth = nativeImage.getWidth();
        int imgHeight = nativeImage.getHeight();
        System.out.println("[IMG] Decoded size: " + imgWidth + "x" + imgHeight + " format=" + nativeImage.format());

        if (imgWidth <= 0 || imgHeight <= 0) {
            nativeImage.close();
            throw new Exception("Invalid image dimensions");
        }

        if (imgWidth > 4096 || imgHeight > 4096) {
            nativeImage.close();
            throw new Exception("Image too large: " + imgWidth + "x" + imgHeight);
        }

        imageDimensionsCache.put(imageUrl, new int[] { imgWidth, imgHeight });

        final NativeImage finalImage = nativeImage;
        System.out.println("[IMG] Scheduling texture creation on render thread");

        if (client != null) {
            client.execute(() -> {
                System.out.println("[IMG] Creating texture on render thread");
                String uniqueId = "img_" + UUID.randomUUID().toString().replace("-", "");
                Identifier texId = ImageTextures.register(Identifier.parse("litematicdownloader:" + uniqueId), finalImage);
                imageCache.put(imageUrl, texId);
                SCALED_IMAGES.putSource(texId, sourceImage);
                if (imageUrl.equals(loadingImageUrl)) {
                    currentImageTexture = texId;
                    int[] dims = imageDimensionsCache.get(imageUrl);
                    if (dims != null) {
                        originalImageWidth = dims[0];
                        originalImageHeight = dims[1];
                    }
                    isLoadingImage = false;
                    System.out.println("[IMG] currentImageTexture set, id=" + texId);
                } else {
                    System.out.println(
                            "[IMG] URL no longer active (loadingImageUrl=" + loadingImageUrl + "), skipping assign");
                }
            });
        } else {
            System.err.println("[IMG] client is null, cannot create texture");
        }
    }

    private byte[] convertImageToPng(byte[] imageData) throws Exception {
        BufferedImage bufferedImage = ImageIO.read(new ByteArrayInputStream(imageData));
        if (bufferedImage == null) {
            throw new Exception("Could not decode image (unsupported format)");
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(bufferedImage, "PNG", out);
        return out.toByteArray();
    }

    private String encodeImageUrl(String url) {
        try {
            URI uri = URI.create(url);
            String path = uri.getPath();
            String encodedPath = path.replace(" ", "%20");
            return uri.getScheme() + "://" + uri.getHost() +
                    (uri.getPort() != -1 ? ":" + uri.getPort() : "") +
                    encodedPath +
                    (uri.getQuery() != null ? "?" + uri.getQuery() : "");
        } catch (Exception e) {
            return url.replace(" ", "%20");
        }
    }

    public void clear() {
        this.postInfo = null;
        this.postDetail = null;
        this.isLoadingDetails = false;
        this.isLoadingImage = false;
        this.currentImageTexture = null;
        this.originalImageWidth = 0;
        this.originalImageHeight = 0;
        this.imageUrls = null;
        this.currentImageIndex = 0;
        this.scrollOffset = 0;
        clearDownloadState();
    }

    private void clearDownloadState() {
        this.downloadGeneration++;
        this.isDownloading = false;
        this.directDownload = false;
        if (downloadButton != null) {
            downloadButton.clearFlash();
        }
        this.availableFiles = null;
        this.isLoadingFiles = false;
        this.downloadStatus = "";
        if (schematicDropdown != null) {
            schematicDropdown.onClose();
            schematicDropdown.setStatusMessage("");
        }
    }

    private void onDownloadButtonClick() {
        if (postInfo == null || isLoadingFiles)
            return;

        if (schematicDropdown.isOpen()) {
            schematicDropdown.onClose();
            return;
        }

        if (availableFiles != null && availableFiles.length > 0) {
            openFilesOrDownload();
            return;
        }

        boolean isLitematicaGenVendor = "LitematicaGen".equalsIgnoreCase(postInfo.vendor()) ||
                "LitematicaShare".equalsIgnoreCase(postInfo.vendor());

        if (isLitematicaGenVendor && postInfo.urlRedirect() != null && !postInfo.urlRedirect().isEmpty()) {
            showRedirectConfirmation();
            return;
        }

        isLoadingFiles = true;
        downloadStatus = "";

        String vendor = postInfo.vendor() != null ? postInfo.vendor() : "minemev";
        String uuid = postInfo.uuid();

        if (uuid != null && uuid.contains("/")) {
            String[] parts = uuid.split("/", 2);
            if (parts.length == 2) {
                vendor = parts[0];
                uuid = parts[1];
            }
        }

        if ("LitematicaGen".equalsIgnoreCase(vendor) || "LitematicaShare".equalsIgnoreCase(vendor)) {
            vendor = "redenmc";
        }

        MinemevNetworkManager.getPostFiles(vendor, uuid)
                .thenAccept(files -> {
                    if (client != null) {
                        client.execute(() -> {
                            availableFiles = files;
                            isLoadingFiles = false;
                            if (files != null && files.length > 0) {
                                openFilesOrDownload();
                            } else {
                                boolean isLitGen = postInfo != null &&
                                        ("LitematicaGen".equalsIgnoreCase(postInfo.vendor()) ||
                                                "LitematicaShare".equalsIgnoreCase(postInfo.vendor()));

                                if (isLitGen && postInfo.urlRedirect() != null && !postInfo.urlRedirect().isEmpty()) {
                                    showRedirectConfirmation();
                                } else {
                                    downloadStatus = "No files available";
                                }
                            }
                        });
                    }
                })
                .exceptionally(throwable -> {
                    if (client != null) {
                        client.execute(() -> {
                            isLoadingFiles = false;
                            String errorMsg = throwable.getMessage();
                            if (errorMsg != null && errorMsg.contains("UnknownHost")) {
                                downloadStatus = "Error: No internet connection";
                            } else if (errorMsg != null && errorMsg.contains("timeout")) {
                                downloadStatus = "Error: Connection timeout";
                            } else {
                                downloadStatus = "Error: Failed to load file list";
                            }
                            System.err.println("Failed to load files: " + errorMsg);
                        });
                    }
                    return null;
                });
    }

    private boolean hasWebsiteOption() {
        return postInfo != null
                && ("LitematicaGen".equalsIgnoreCase(postInfo.vendor()) || "LitematicaShare".equalsIgnoreCase(postInfo.vendor()))
                && postInfo.urlRedirect() != null && !postInfo.urlRedirect().isEmpty();
    }

    private void openFilesOrDownload() {
        if (availableFiles != null && availableFiles.length == 1 && !hasWebsiteOption()) {
            directDownload = true;
            downloadSchematic(availableFiles[0]);
        } else {
            directDownload = false;
            showSchematicDropdown();
        }
    }

    private void onDownloadFailed(int generation, String message) {
        if (generation != downloadGeneration) return;
        isDownloading = false;
        directDownload = false;
        if (downloadButton != null) {
            String shown = message == null ? "Download failed" : message.replaceFirst("^Error: ", "");
            downloadButton.showError(shown);
        }
    }

    private void showSchematicDropdown() {
        if (availableFiles == null || availableFiles.length == 0)
            return;

        List<DropdownWidget.DropdownItem> items = new ArrayList<>();

        boolean isLitematicaGenVendor = postInfo != null &&
                ("LitematicaGen".equalsIgnoreCase(postInfo.vendor()) ||
                        "LitematicaShare".equalsIgnoreCase(postInfo.vendor()));

        if (isLitematicaGenVendor && postInfo.urlRedirect() != null && !postInfo.urlRedirect().isEmpty()) {
            items.add(new DropdownWidget.DropdownItem("View on website", "WEBSITE_LINK"));
        }

        for (MinemevFileInfo file : availableFiles) {
            String displayText = file.getDefaultFileName();
            if (file.getFileSize() > 0) {
                displayText += " (" + formatFileSize(file.getFileSize()) + ")";
            }
            items.add(new DropdownWidget.DropdownItem(displayText, file));
        }

        schematicDropdown.setItems(items);
        schematicDropdown.setStatusMessage(downloadStatus);

        if (downloadButton != null) {
            schematicDropdown.setPosition(
                    downloadButton.getX(),
                    downloadButton.getY() - 2 - schematicDropdown.getExpandedHeight());
        }

        schematicDropdown.open();
    }

    private void onSchematicSelected(DropdownWidget.DropdownItem item) {
        if (item == null)
            return;

        if ("WEBSITE_LINK".equals(item.getData())) {
            if (schematicDropdown != null) {
                schematicDropdown.onClose();
            }
            showRedirectConfirmation();
            return;
        }

        if (!(item.getData() instanceof MinemevFileInfo))
            return;

        MinemevFileInfo file = (MinemevFileInfo) item.getData();
        downloadSchematic(file);
    }

    private static boolean looksLikeSchematic(byte[] payload) {
        if (payload == null || payload.length < 4) {
            return false;
        }
        int b0 = payload[0] & 0xFF;
        int b1 = payload[1] & 0xFF;
        if (b0 == 0x1F && b1 == 0x8B) {
            return true;
        }
        if (b0 == 0x0A) {
            return true;
        }
        return b0 == 'P' && b1 == 'K';
    }

    private static final java.util.Set<String> KNOWN_EXTENSIONS =
            java.util.Set.of(".litematic", ".schematic", ".schem", ".nbt", ".mcstructure");

    private static String extensionFor(MinemevFileInfo file) {
        String name = file.getDefaultFileName();
        if (name != null) {
            int dot = name.lastIndexOf('.');
            if (dot > 0) {
                String fromName = name.substring(dot).toLowerCase();
                if (KNOWN_EXTENSIONS.contains(fromName)) {
                    return fromName;
                }
            }
        }

        String type = file.getFileType();
        if (type != null && !type.isBlank()) {
            String t = type.toLowerCase().trim();
            if (!t.startsWith(".")) {
                t = "." + t;
            }
            if (KNOWN_EXTENSIONS.contains(t)) {
                return t;
            }
        }
        return ".litematic";
    }

    private void downloadSchematic(MinemevFileInfo file) {
        isDownloading = true;
        final int generation = downloadGeneration;
        if (downloadButton != null) {
            downloadButton.clearFlash();
        }
        if (schematicDropdown != null) {
            schematicDropdown.onClose();
        }

        new Thread(() -> {
            try {
                String downloadUrl = file.getDownloadUrl();
                if (downloadUrl == null || downloadUrl.isEmpty()) {
                    client.execute(() -> {
                        onDownloadFailed(generation, "Invalid download URL");
                    });
                    System.err.println("[Download] Invalid download URL");
                    return;
                }

                System.out.println("[Download] Starting download from: " + downloadUrl);
                System.out.println("[Download] File: " + file.getDefaultFileName());

                int lastSlash = downloadUrl.lastIndexOf('/');
                String base = downloadUrl.substring(0, lastSlash + 1);
                String filename = URLDecoder.decode(downloadUrl.substring(lastSlash + 1), StandardCharsets.UTF_8);
                String encodedUrl = base + URLEncoder.encode(filename, StandardCharsets.UTF_8).replace("+", "%20");

                byte[] payload;
                PluginSource plugin = PluginRegistry.get(postInfo.vendor());
                if (plugin != null) {
                    payload = plugin.download(encodedUrl);
                    System.out.println("[Download] Plugin " + plugin.id() + " returned " + payload.length + " bytes");
                } else {
                    HttpClient httpClient = HttpClient.newBuilder()
                            .connectTimeout(Duration.ofSeconds(30))
                            .followRedirects(HttpClient.Redirect.ALWAYS)
                            .build();

                    HttpRequest request = HttpRequest.newBuilder()
                            .uri(URI.create(encodedUrl))
                            .GET()
                            .header("User-Agent", "LitematicDownloader/1.0")
                            .build();

                    HttpResponse<byte[]> response = httpClient.send(request, HttpResponse.BodyHandlers.ofByteArray());

                    if (response.statusCode() != 200) {
                        String errorMsg;
                        switch (response.statusCode()) {
                            case 404:
                                errorMsg = "Error: File not found on server";
                                break;
                            case 403:
                                errorMsg = "Error: Access denied";
                                break;
                            case 500:
                            case 502:
                            case 503:
                                errorMsg = "Error: Server error (" + response.statusCode() + ")";
                                break;
                            case 429:
                                errorMsg = "Error: Too many requests, try again later";
                                break;
                            default:
                                errorMsg = "Download failed: HTTP " + response.statusCode();
                        }
                        System.err.println("[Download] " + errorMsg);
                        client.execute(() -> {
                            onDownloadFailed(generation, errorMsg);
                        });
                        return;
                    }
                    payload = response.body();
                }

                if (!looksLikeSchematic(payload)) {
                    System.err.println("[Download] Not a schematic (" + payload.length + " bytes) from " + downloadUrl);
                    final String pageUrl = postInfo != null && postInfo.urlRedirect() != null
                            ? postInfo.urlRedirect() : downloadUrl;
                    client.execute(() -> {
                        onDownloadFailed(generation, "Not downloadable here. The site may require an account.");
                        confirmPopup = new ConfirmPopup(
                                null,
                                "Download Not Available",
                                "The site did not return a schematic file, so it cannot be downloaded in-game. "
                                        + "It may require an account.\n\nOpen the page in your browser?\n\n"
                                        + pageUrl,
                                () -> {
                                    try {
                                        Blaze3D.openUri(URI.create(pageUrl));
                                    } catch (Exception e) {
                                        System.err.println("[Download] Failed to open URL: " + e.getMessage());
                                    }
                                    closeConfirmPopup();
                                },
                                this::closeConfirmPopup,
                                "Open");
                    });
                    return;
                }

                Path schematicsPath = Paths.get(DownloadSettings.getInstance().getAbsoluteDownloadPath());
                File schematicsDir = schematicsPath.toFile();
                if (!schematicsDir.exists()) {
                    boolean created = schematicsDir.mkdirs();
                    System.out.println("[Download] Created schematics directory: " + created);
                }
                System.out.println("[Download] Schematics directory: " + schematicsDir.getAbsolutePath());

                String fileName = SafeFileName.sanitize(file.getDefaultFileName(), "schematic");
                String extension = extensionFor(file);

                if (SchematicConverter.isConvertible(fileName) || SchematicConverter.isConvertible(extension)) {
                    String stem = fileName.contains(".") ? fileName.substring(0, fileName.lastIndexOf('.')) : fileName;
                    try {
                        payload = SchematicConverter.toLitematic(payload, stem);
                        fileName = stem;
                        extension = ".litematic";
                        System.out.println("[Download] Converted schematic to litematic: " + payload.length + " bytes");
                    } catch (Exception e) {
                        System.err.println("[Download] Conversion failed: " + e.getMessage());
                        final String failure = e.getMessage();
                        client.execute(() -> {
                            onDownloadFailed(generation, "Could not convert schematic: " + failure);
                        });
                        return;
                    }
                }

                if (!fileName.toLowerCase().endsWith(extension)) {
                    fileName += extension;
                }

                File outputFile = new File(schematicsDir, fileName);

                int counter = 1;
                while (outputFile.exists()) {
                    String baseName = fileName.substring(0, fileName.length() - extension.length());
                    outputFile = new File(schematicsDir, baseName + "_" + counter + extension);
                    counter++;
                }

                try (FileOutputStream fos = new FileOutputStream(outputFile)) {
                    fos.write(payload);
                }

                final String finalFileName = outputFile.getName();
                final String finalPath = outputFile.getAbsolutePath();
                client.execute(() -> {
                    if (generation != downloadGeneration) return;
                    isDownloading = false;
                    directDownload = false;
                    if (downloadButton != null) {
                        downloadButton.showSuccess("Downloaded");
                    }
                    System.out.println("Downloaded schematic to: " + finalPath);
                });

            } catch (Exception e) {
                client.execute(() -> {
                    String errorMsg;
                    if (e instanceof java.net.UnknownHostException) {
                        errorMsg = "Error: No internet connection";
                    } else if (e instanceof java.net.SocketTimeoutException) {
                        errorMsg = "Error: Connection timeout";
                    } else if (e instanceof java.io.FileNotFoundException) {
                        errorMsg = "Error: File not found";
                    } else if (e instanceof java.io.IOException && e.getMessage().contains("Permission denied")) {
                        errorMsg = "Error: Cannot write to disk (permission denied)";
                    } else if (e instanceof java.io.IOException && e.getMessage().contains("No space")) {
                        errorMsg = "Error: Not enough disk space";
                    } else {
                        String msg = e.getMessage();
                        if (msg != null && msg.length() > 40) {
                            msg = msg.substring(0, 37) + "...";
                        }
                        errorMsg = "Error: " + (msg != null ? msg : "Unknown error");
                    }

                    onDownloadFailed(generation, errorMsg);
                    System.err.println("Failed to download schematic: " + e.getMessage());
                    e.printStackTrace();
                });
            }
        }).start();
    }

    private String formatFileSize(long bytes) {
        if (bytes < 1024)
            return bytes + " B";
        if (bytes < 1024 * 1024)
            return String.format("%.1f KB", bytes / 1024.0);
        return String.format("%.1f MB", bytes / (1024.0 * 1024.0));
    }

    private void showRedirectConfirmation() {
        if (postInfo == null || postInfo.urlRedirect() == null)
            return;

        confirmPopup = new ConfirmPopup(
                null,
                "Leaving Mod",
                "LitematicaGen posts are not supported in this version :(\n\nYou are about to open an external website:\n\n"
                        + postInfo.urlRedirect() + "\n\nDo you want to continue?",
                this::openRedirectUrl,
                this::closeConfirmPopup,
                "Continue");
    }

    private void openRedirectUrl() {
        if (postInfo != null && postInfo.urlRedirect() != null && !postInfo.urlRedirect().isEmpty()) {
            try {
                Blaze3D.openUri(URI.create(postInfo.urlRedirect()));
            } catch (Exception e) {
                System.err.println("[PostDetailPanel] ERROR - Failed to open URL: " + e.getMessage());
            }
        }
        closeConfirmPopup();
    }

    private void closeConfirmPopup() {
        confirmPopup = null;
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor context) {
        int mouseX = context.mouseX();
        int mouseY = context.mouseY();
        float delta = context.partialTicks();
        int renderMouseX = mouseX;
        int renderMouseY = mouseY;

        if (confirmPopup != null) {
            renderMouseX = -1;
            renderMouseY = -1;
        } else if (schematicDropdown != null && schematicDropdown.isOpen()
                && schematicDropdown.isMouseOver(mouseX, mouseY)) {
            renderMouseX = -1;
            renderMouseY = -1;
        }

        UIDraw.sidePanel(context, x, y, x + width, boxBottom());
        renderDownloadButton(context, renderMouseX, renderMouseY, delta);

        if (postInfo == null) {
            String text = UIDraw.ellipsize("Select a schematic to view details", width - PAD * 2);
            UIDraw.centeredText(context, text, x + width / 2,
                    y + (boxBottom() - y - UITheme.Typography.CAP_HEIGHT) / 2, UITheme.Colors.TEXT_MUTED);
            return;
        }

        context.enableScissor(x + 1, contentTop(), x + width - 1, contentBottom());

        int currentY = imageContainerY();
        contentHeight = PAD;

        int containerWidth = getDisplayImageWidth();
        int containerHeight = getDisplayImageHeight();

        int actualImageWidth = getActualImageWidth();
        int actualImageHeight = getActualImageHeight();

        int containerX = x + PAD;
        int containerY = currentY;

        int imageX = containerX + (containerWidth - actualImageWidth) / 2;
        int imageY = containerY + (containerHeight - actualImageHeight) / 2;

        UIDraw.panel(context, containerX - 1, containerY - 1, containerX + containerWidth + 1, containerY + containerHeight + 1,
                UITheme.Colors.FIELD_BG, UITheme.Colors.FIELD_BORDER);
        if (isLoadingImage) {
            imageLoadingSpinner.setPosition(
                    containerX + containerWidth / 2 - imageLoadingSpinner.getWidth() / 2,
                    containerY + containerHeight / 2 - imageLoadingSpinner.getHeight() / 2);
            imageLoadingSpinner.extractRenderState(context);
        } else if (currentImageTexture != null) {
            double guiScale = client != null ? client.getWindow().getGuiScale() : 1.0;
            Identifier exact = SCALED_IMAGES.get(currentImageTexture,
                    (int) Math.round(actualImageWidth * guiScale), (int) Math.round(actualImageHeight * guiScale));
            context.blit(exact != null ? exact : currentImageTexture, imageX, imageY, imageX + actualImageWidth,
                    imageY + actualImageHeight, 0.0f, 1.0f, 0.0f, 1.0f);
        } else {
            String noImg = isCompactMode() ? "..." : "No image";
            UIDraw.centeredText(context, noImg, containerX + containerWidth / 2,
                    containerY + (containerHeight - UITheme.Typography.CAP_HEIGHT) / 2, UITheme.Colors.TEXT_MUTED);
        }

        currentY += containerHeight + UITheme.Dimensions.PADDING;
        contentHeight += containerHeight + UITheme.Dimensions.PADDING;

        if (imageUrls != null && imageUrls.length > 1) {
            String indicator = String.format("%d / %d", currentImageIndex + 1, imageUrls.length);
            int indicatorWidth = client.font.width(indicator);
            int indicatorX = x + (width - indicatorWidth) / 2;
            int btnY = currentY;

            updateCarouselButtons(btnY);

            if (prevImageButton != null) {
                if (renderMouseX < 0) {
                    context.extractWithoutMouse(() -> prevImageButton.extractRenderState(context));
                } else {
                    prevImageButton.extractRenderState(context);
                }
            }

            UIDraw.text(context, indicator, indicatorX, UIDraw.bevelContentY(btnY, CONTROL_H), UITheme.Colors.TEXT_SUBTITLE);

            if (nextImageButton != null) {
                if (renderMouseX < 0) {
                    context.extractWithoutMouse(() -> nextImageButton.extractRenderState(context));
                } else {
                    nextImageButton.extractRenderState(context);
                }
            }

            currentY += CONTROL_H + PAD;
            contentHeight += CONTROL_H + PAD;
        }

        String title = postInfo.title() != null ? postInfo.title() : "Untitled";
        drawWrappedText(context, title, x + UITheme.Dimensions.PADDING, currentY,
                width - UITheme.Dimensions.PADDING * 2, UITheme.Colors.TEXT_HIGHLIGHT);
        int titleHeight = getWrappedTextHeight(title, width - UITheme.Dimensions.PADDING * 2);
        currentY += titleHeight + 8;
        contentHeight += titleHeight + 8;

        String author = "By " + (postInfo.author() != null ? postInfo.author() : "Unknown");
        UIDraw.text(context, UIDraw.ellipsize(author, width - PAD * 2), x + PAD, currentY, UITheme.Colors.TEXT_SUBTITLE);
        currentY += 12;
        contentHeight += 12;

        UIDraw.iconText(context, UIIcon.DOWNLOAD, postInfo.downloads() + " downloads", x + PAD, currentY, UITheme.Colors.TEXT_SUBTITLE);
        currentY += 16;
        contentHeight += 16;

        String[] tags = postInfo.tags();
        if (tags != null && tags.length > 0) {
            UIDraw.text(context, "Tags", x + PAD, currentY, UITheme.Colors.TEXT_MUTED);
            currentY += 12;
            contentHeight += 12;

            int tagX = x + UITheme.Dimensions.PADDING;
            for (String tag : tags) {
                int tagWidth = client.font.width(tag) + 8;
                if (tagX + tagWidth > x + width - UITheme.Dimensions.PADDING) {
                    tagX = x + UITheme.Dimensions.PADDING;
                    currentY += 14;
                    contentHeight += 14;
                }
                UIDraw.panel(context, tagX, currentY, tagX + tagWidth, currentY + 12, UITheme.Colors.SURFACE, UITheme.Colors.PANEL_BORDER);
                UIDraw.text(context, tag, tagX + 4, UIDraw.flatContentY(currentY, 12), UITheme.Colors.TEXT_TAG);
                tagX += tagWidth + 4;
            }
            currentY += 16;
            contentHeight += 16;
        }

        String[] versions = postInfo.versions();
        if (versions != null && versions.length > 0) {
            UIDraw.text(context, "Versions", x + PAD, currentY, UITheme.Colors.TEXT_MUTED);
            currentY += 12;
            contentHeight += 12;

            StringBuilder versionText = new StringBuilder();
            for (int i = 0; i < Math.min(5, versions.length); i++) {
                if (i > 0)
                    versionText.append(", ");
                versionText.append(versions[i]);
            }
            if (versions.length > 5) {
                versionText.append("... (+").append(versions.length - 5).append(" more)");
            }
            UIDraw.text(context, UIDraw.ellipsize(versionText.toString(), width - PAD * 2), x + PAD, currentY, UITheme.Colors.TEXT_TAG);
            currentY += 16;
            contentHeight += 16;
        }

        if (postDetail != null && postDetail.getDescription() != null && !postDetail.getDescription().isEmpty()) {
            currentY += 8;
            contentHeight += 8;
            UIDraw.text(context, "Description", x + PAD, currentY, UITheme.Colors.TEXT_MUTED);
            currentY += 12;
            contentHeight += 12;

            String desc = postDetail.getDescription();
            if (!desc.equals(descriptionSource)) {
                descriptionSource = desc;
                descriptionComponent = HtmlText.toComponent(desc);
            }
            int descMaxWidth = width - UITheme.Dimensions.PADDING * 2;
            context.textWithWordWrap(client.font, descriptionComponent,
                    x + UITheme.Dimensions.PADDING, currentY, descMaxWidth, UITheme.Colors.TEXT_TAG);
            int descHeight = client.font.wordWrapHeight(descriptionComponent, descMaxWidth);
            currentY += descHeight;
            contentHeight += descHeight;
        } else if (isLoadingDetails) {
            currentY += 8;
            UIDraw.text(context, "Loading details...", x + PAD, currentY, UITheme.Colors.TEXT_MUTED);
            currentY += 20;
            contentHeight += 20;
        }

        if (postInfo != null && "redenmc".equalsIgnoreCase(postInfo.vendor()) &&
                postInfo.urlRedirect() != null && !postInfo.urlRedirect().isEmpty()) {
            currentY += 8;
            contentHeight += 8;

            int btnWidth = Math.min(width - PAD * 2, UIDraw.font().width("View on website") + UIIcon.SIZE + 4 + 16);
            int btnHeight = UITheme.Dimensions.BUTTON_HEIGHT;
            int btnX = x + UITheme.Dimensions.PADDING;
            int btnY = currentY;

            if (redirectLinkButton == null) {
                redirectLinkButton = new CustomButton(
                        btnX, btnY, btnWidth, btnHeight,
                        Component.literal("View on website"),
                        button -> showRedirectConfirmation());
                redirectLinkButton.setIcon(UIIcon.EXTERNAL);
            } else {
                redirectLinkButton.setX(btnX);
                redirectLinkButton.setY(btnY);
            }

            if (renderMouseX < 0) {
                context.extractWithoutMouse(() -> redirectLinkButton.extractRenderState(context));
            } else {
                redirectLinkButton.extractRenderState(context);
            }
            currentY += btnHeight + 8;
            contentHeight += btnHeight + 8;
        } else {
            redirectLinkButton = null;
        }

        contentHeight += UITheme.Dimensions.PADDING * 2;

        context.disableScissor();

        if (scrollOffset > maxScroll()) {
            scrollOffset = maxScroll();
        }
        if (maxScroll() > 0) {
            scrollBar.setScrollData(contentHeight, visibleHeight());
            scrollBar.setScrollPercentage(scrollOffset / Math.max(1, maxScroll()));
            if (scrollBar.updateAndRender(context, mouseX, mouseY, delta, 0L)) {
                scrollOffset = scrollBar.getScrollPercentage() * maxScroll();
            }
            if (scrollOffset > 0) {
                UIDraw.fadeTop(context, x + 1, contentTop(), x + width - 1, UITheme.Dimensions.FADE_HEIGHT, UITheme.Colors.PANEL_BG);
            }
            if (scrollOffset < maxScroll()) {
                UIDraw.fadeBottom(context, x + 1, contentBottom(), x + width - 1, UITheme.Dimensions.FADE_HEIGHT, UITheme.Colors.PANEL_BG);
            }
        }

        if (schematicDropdown != null && schematicDropdown.isOpen()) {
            schematicDropdown.extractRenderState(context);
        }

        if (confirmPopup != null) {
            confirmPopup.extractRenderState(context);
        }

    }

    private void renderDownloadButton(GuiGraphicsExtractor context, int mouseX, int mouseY, float delta) {
        int footerY = y + height - CONTROL_H;
        String label = width < 120 ? "" : (isLoadingFiles ? "Loading files..." : isDownloading ? "Downloading..." : "Download");
        if (downloadButton == null) {
            downloadButton = new CustomButton(x, footerY, width, CONTROL_H, Component.literal(label),
                    button -> onDownloadButtonClick());
            downloadButton.setIcon(UIIcon.DOWNLOAD).setStyle(ButtonStyle.PRIMARY);
        }
        downloadButton.setX(x);
        downloadButton.setY(footerY);
        downloadButton.setWidth(width);
        downloadButton.setMessage(Component.literal(label));
        downloadButton.active = postInfo != null && !isLoadingFiles && !isDownloading;
        downloadButton.extractRenderState(context);
    }

    public boolean hasImageViewerOpen() {
        return imageViewer != null;
    }

    public void renderImageViewer(GuiGraphicsExtractor context, int mouseX, int mouseY, float delta) {
        if (imageViewer == null) return;
        if (viewerWaitingForImage && !isLoadingImage) {
            viewerWaitingForImage = false;
            imageViewer = null;
            openImageViewer();
            if (imageViewer == null) return;
        }
        imageViewer.render(context, mouseX, mouseY, delta);
        if (viewerWaitingForImage && client != null && client.getWindow() != null) {
            int screenWidth = client.getWindow().getGuiScaledWidth();
            int screenHeight = client.getWindow().getGuiScaledHeight();
            int top = UITheme.Dimensions.PADDING * 2 + UITheme.Dimensions.BUTTON_HEIGHT;
            int bottom = screenHeight - VIEWER_NAV_AREA - 2;
            context.fill(0, top, screenWidth, bottom, UITheme.Colors.BACKGROUND);
            imageLoadingSpinner.setPosition(
                    screenWidth / 2 - imageLoadingSpinner.getWidth() / 2,
                    (top + bottom) / 2 - imageLoadingSpinner.getHeight() / 2);
            imageLoadingSpinner.extractRenderState(context);
        }
    }

    private void drawWrappedText(GuiGraphicsExtractor context, String text, int textX, int textY, int maxWidth,
            int color) {
        if (text == null || text.isEmpty())
            return;

        int lineY = textY;

        String[] paragraphs = text.split("\\r?\\n");

        for (String paragraph : paragraphs) {
            if (paragraph.isEmpty()) {
                lineY += 10;
                continue;
            }

            String[] words = paragraph.split(" ");
            StringBuilder line = new StringBuilder();

            for (String word : words) {
                String testLine = !line.isEmpty() ? line + " " + word : word;
                int testWidth = client.font.width(testLine);

                if (testWidth > maxWidth && !line.isEmpty()) {
                    UIDraw.text(context, line.toString(), textX, lineY, color);
                    line = new StringBuilder(word);
                    lineY += 10;
                } else {
                    line = new StringBuilder(testLine);
                }
            }

            if (!line.isEmpty()) {
                UIDraw.text(context, line.toString(), textX, lineY, color);
                lineY += 10;
            }
        }
    }

    private int getWrappedTextHeight(String text, int maxWidth) {
        if (text == null || text.isEmpty())
            return 10;

        int lines = 0;

        String[] paragraphs = text.split("\\r?\\n");

        for (String paragraph : paragraphs) {
            if (paragraph.isEmpty()) {
                lines++;
                continue;
            }

            String[] words = paragraph.split(" ");
            StringBuilder line = new StringBuilder();
            int paragraphLines = 1;

            for (String word : words) {
                String testLine = !line.isEmpty() ? line + " " + word : word;
                int testWidth = client.font.width(testLine);

                if (testWidth > maxWidth && !line.isEmpty()) {
                    line = new StringBuilder(word);
                    paragraphLines++;
                } else {
                    line = new StringBuilder(testLine);
                }
            }

            lines += paragraphLines;
        }

        return Math.max(lines, 1) * 10;
    }

    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (imageViewer != null) {
            return imageViewer.mouseClicked(mouseX, mouseY, button);
        }

        if (confirmPopup != null) {
            return confirmPopup.mouseClicked(mouseX, mouseY, button);
        }

        if (schematicDropdown != null && schematicDropdown.isOpen()) {
            if (schematicDropdown.isMouseOver(mouseX, mouseY)) {
                boolean handled = schematicDropdown.mouseClicked(mouseX, mouseY, button);
                return handled;
            } else {
                schematicDropdown.onClose();
            }
        }

        if (mouseX < x || mouseX >= x + width || mouseY < y || mouseY >= y + height) {
            return false;
        }

        System.out.println("[PostDetailPanel] mouseClicked - x:" + mouseX + " y:" + mouseY + " button:" + button);

        if (button == InputConstants.MOUSE_BUTTON_LEFT && downloadButton != null && postInfo != null) {
            boolean isOverDownload = mouseX >= downloadButton.getX() &&
                    mouseX < downloadButton.getX() + downloadButton.getWidth() &&
                    mouseY >= downloadButton.getY() &&
                    mouseY < downloadButton.getY() + downloadButton.getHeight();
            if (isOverDownload && downloadButton.active) {
                UIDraw.playClick();
                onDownloadButtonClick();
                return true;
            }
        }

        if (button == InputConstants.MOUSE_BUTTON_LEFT && redirectLinkButton != null) {
            boolean isOverRedirect = mouseX >= redirectLinkButton.getX() &&
                    mouseX < redirectLinkButton.getX() + redirectLinkButton.getWidth() &&
                    mouseY >= redirectLinkButton.getY() &&
                    mouseY < redirectLinkButton.getY() + redirectLinkButton.getHeight();
            if (isOverRedirect) {
                UIDraw.playClick();
                showRedirectConfirmation();
                return true;
            }
        }

        if (scrollBar != null && scrollBar.mouseClicked(mouseX, mouseY, button)) {
            System.out.println("[PostDetailPanel] Scrollbar handled the click");
            return true;
        }

        if (button == InputConstants.MOUSE_BUTTON_LEFT && currentImageTexture != null && !isLoadingImage && postInfo != null) {
            int contentStartY = contentTop();
            int currentY = imageContainerY();

            int containerWidth = getDisplayImageWidth();
            int containerHeight = getDisplayImageHeight();
            int actualImageWidth = getActualImageWidth();
            int actualImageHeight = getActualImageHeight();

            int containerX = x + PAD;
            int containerY = currentY;
            int imageX = containerX + (containerWidth - actualImageWidth) / 2;
            int imageY = containerY + (containerHeight - actualImageHeight) / 2;

            if (mouseX >= imageX && mouseX < imageX + actualImageWidth &&
                    mouseY >= imageY && mouseY < imageY + actualImageHeight &&
                    mouseY >= contentStartY && mouseY < contentBottom()) {
                openImageViewer();
                return true;
            }
        }

        if (button == InputConstants.MOUSE_BUTTON_LEFT && imageUrls != null && imageUrls.length > 1) {
            if (prevImageButton != null) {
                System.out.println("[PostDetailPanel] Checking prev button - btnX:" + prevImageButton.getX() +
                        " btnY:" + prevImageButton.getY() + " btnW:" + prevImageButton.getWidth() +
                        " btnH:" + prevImageButton.getHeight());
                boolean isOverPrev = mouseX >= prevImageButton.getX() &&
                        mouseX < prevImageButton.getX() + prevImageButton.getWidth() &&
                        mouseY >= prevImageButton.getY() &&
                        mouseY < prevImageButton.getY() + prevImageButton.getHeight();
                if (isOverPrev) {
                    UIDraw.playClick();
                    System.out.println("[PostDetailPanel] Previous button clicked!");
                    previousImage();
                    return true;
                }
            }

            if (nextImageButton != null) {
                System.out.println("[PostDetailPanel] Checking next button - btnX:" + nextImageButton.getX() +
                        " btnY:" + nextImageButton.getY() + " btnW:" + nextImageButton.getWidth() +
                        " btnH:" + nextImageButton.getHeight());
                boolean isOverNext = mouseX >= nextImageButton.getX() &&
                        mouseX < nextImageButton.getX() + nextImageButton.getWidth() &&
                        mouseY >= nextImageButton.getY() &&
                        mouseY < nextImageButton.getY() + nextImageButton.getHeight();
                if (isOverNext) {
                    UIDraw.playClick();
                    System.out.println("[PostDetailPanel] Next button clicked!");
                    nextImage();
                    return true;
                }
            }
        }

        return true;
    }

    private void previousImage() {
        if (imageUrls != null && imageUrls.length > 1) {
            currentImageIndex = (currentImageIndex - 1 + imageUrls.length) % imageUrls.length;
            loadImage(imageUrls[currentImageIndex]);
        }
    }

    private void nextImage() {
        if (imageUrls != null && imageUrls.length > 1) {
            currentImageIndex = (currentImageIndex + 1) % imageUrls.length;
            loadImage(imageUrls[currentImageIndex]);
        }
    }

    private void openImageViewer() {
        if (currentImageTexture != null && client != null && client.getWindow() != null) {
            int screenWidth = client.getWindow().getGuiScaledWidth();
            int screenHeight = client.getWindow().getGuiScaledHeight();

            int totalImages = (imageUrls != null) ? imageUrls.length : 1;

            imageViewer = new ImageViewerWidget(
                    client,
                    currentImageTexture,
                    originalImageWidth,
                    originalImageHeight,
                    currentImageIndex,
                    totalImages,
                    this::previousImageInViewer,
                    this::nextImageInViewer,
                    this::closeImageViewer);
            Identifier viewerTexture = currentImageTexture;
            imageViewer.setTextureSource((w, h) -> SCALED_IMAGES.get(viewerTexture, w, h));
            imageViewer.updateLayout(screenWidth, screenHeight);
        }
    }

    private void previousImageInViewer() {
        if (imageUrls != null && imageUrls.length > 1) {
            currentImageIndex = (currentImageIndex - 1 + imageUrls.length) % imageUrls.length;
            loadImage(imageUrls[currentImageIndex]);
            closeImageViewer();
            openImageViewer();
            viewerWaitingForImage = isLoadingImage;
        }
    }

    private void nextImageInViewer() {
        if (imageUrls != null && imageUrls.length > 1) {
            currentImageIndex = (currentImageIndex + 1) % imageUrls.length;
            loadImage(imageUrls[currentImageIndex]);
            closeImageViewer();
            openImageViewer();
            viewerWaitingForImage = isLoadingImage;
        }
    }

    private void closeImageViewer() {
        imageViewer = null;
        viewerWaitingForImage = false;
    }

    public boolean mouseDragged(double mouseX, double mouseY, int button, double deltaX, double deltaY) {
        if (scrollBar != null
                && (scrollBar.isDragging() || scrollBar.mouseDragged(mouseX, mouseY, button, deltaX, deltaY))) {
            scrollOffset = scrollBar.getScrollPercentage() * maxScroll();
            return true;
        }
        return false;
    }

    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (imageViewer != null) {
            return imageViewer.mouseReleased(mouseX, mouseY, button);
        }

        if (scrollBar != null && scrollBar.mouseReleased(mouseX, mouseY, button)) {
            return true;
        }
        return false;
    }

    public boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
        if (imageViewer != null) {
            return true;
        }

        if (schematicDropdown != null && schematicDropdown.isOpen()) {
            if (schematicDropdown.mouseScrolled(mouseX, mouseY, horizontalAmount, verticalAmount)) {
                return true;
            }
        }

        if (mouseX >= x && mouseX < x + width && mouseY >= y && mouseY < boxBottom()) {
            scrollOffset = Math.max(0, Math.min(maxScroll(), scrollOffset - verticalAmount * 20));
            return true;
        }
        return false;
    }

    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (confirmPopup != null && keyCode == InputConstants.KEY_ESCAPE) {
            closeConfirmPopup();
            return true;
        }

        if (imageViewer != null) {
            return imageViewer.keyPressed(keyCode, scanCode, modifiers);
        }

        if (imageUrls != null && imageUrls.length > 1) {
            if (keyCode == InputConstants.KEY_LEFT) {
                previousImage();
                return true;
            } else if (keyCode == InputConstants.KEY_RIGHT) {
                nextImage();
                return true;
            }
        }
        return false;
    }

    @Override
    public void setFocused(boolean focused) {
    }

    @Override
    public boolean isFocused() {
        return false;
    }
}
