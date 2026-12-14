package com.luogen.filehub.ui;

import android.net.Uri;
import android.os.Bundle;

import androidx.annotation.Nullable;
import androidx.browser.customtabs.CustomTabsService;
import androidx.browser.customtabs.CustomTabsSessionToken;

import java.util.List;

/**
 * 让罗根成为系统里可用的 Custom Tabs 浏览器。
 *
 * 很多 App（GitHub、各类 OAuth 授权页）不会直接发 ACTION_VIEW，
 * 而是绑定默认浏览器的 Custom Tabs 服务。默认浏览器如果不实现这个服务，
 * 系统就会回退到 Edge/Chrome/Firefox，表现为“明明设了罗根，三点菜单却是别的浏览器”。
 *
 * 这里只做最小但完整的服务端：接受预热、会话和预加载请求，真正的页面仍由
 * MainActivity 的 WebView 打开。不做远程渲染，也不会把用户数据交给调用方。
 */
public class LuogenCustomTabsService extends CustomTabsService {

    @Override
    protected boolean warmup(long flags) {
        return true;
    }

    @Override
    protected boolean newSession(CustomTabsSessionToken sessionToken) {
        return true;
    }

    @Override
    protected boolean mayLaunchUrl(
            CustomTabsSessionToken sessionToken,
            @Nullable Uri url,
            @Nullable Bundle extras,
            @Nullable List<Bundle> otherLikelyBundles) {
        return true;
    }

    @Override
    protected boolean updateVisuals(
            CustomTabsSessionToken sessionToken,
            @Nullable Bundle bundle) {
        return true;
    }

    @Override
    @Nullable
    protected Bundle extraCommand(@Nullable String commandName, @Nullable Bundle args) {
        return null;
    }

    @Override
    protected boolean requestPostMessageChannel(
            CustomTabsSessionToken sessionToken,
            @Nullable Uri postMessageOrigin) {
        return false;
    }

    @Override
    protected int postMessage(
            CustomTabsSessionToken sessionToken,
            @Nullable String message,
            @Nullable Bundle extras) {
        return RESULT_FAILURE_MESSAGING_ERROR;
    }

    @Override
    protected boolean validateRelationship(
            CustomTabsSessionToken sessionToken,
            int relation,
            @Nullable Uri origin,
            @Nullable Bundle extras) {
        return false;
    }

    @Override
    protected boolean receiveFile(
            CustomTabsSessionToken sessionToken,
            @Nullable Uri uri,
            int purpose,
            @Nullable Bundle extras) {
        return false;
    }
}
