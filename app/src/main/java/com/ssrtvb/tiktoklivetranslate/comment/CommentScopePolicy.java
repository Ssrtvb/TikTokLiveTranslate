package com.ssrtvb.tiktoklivetranslate.comment;

import com.ssrtvb.tiktoklivetranslate.compat.NativeCommentIdentity;

/** Automatic only. Explicit manual actions can still select an out-of-scope comment. */
final class CommentScopePolicy {
    private CommentScopePolicy() { }

    static boolean allows(String scope, Object message, long ownerId, long accountId, boolean own, boolean includeOwn) {
        if (message == null || own && !includeOwn) return false;
        if ("host".equals(scope)) return ownerId > 0 && NativeCommentIdentity.senderId(message) == ownerId;
        if ("me".equals(scope)) return NativeCommentIdentity.addressedTo(message, accountId);
        return "all".equals(scope);
    }
}
