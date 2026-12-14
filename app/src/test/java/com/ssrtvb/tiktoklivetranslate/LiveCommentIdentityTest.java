package com.ssrtvb.tiktoklivetranslate;

import org.junit.Test;

import static org.junit.Assert.*;

public class LiveCommentIdentityTest {
    @Test public void actualMessageShapeMatchesOnlyTheSamePositiveId() {
        Message message = new Message(new User(123L), "hello");
        assertTrue(LiveCommentIdentity.isOwn(message, "123"));
        assertFalse(LiveCommentIdentity.isOwn(message, "124"));
        assertTrue(LiveCommentIdentity.isOwn(new Message(new User(Long.MAX_VALUE), "hello"),
                Long.toString(Long.MAX_VALUE)));
    }

    @Test public void equalNamesAndCommentsCannotMakeAnotherUserSelf() {
        Message own = new Message(new User(123L), "same comment");
        Message other = new Message(new User(456L), "same comment");
        assertEquals(own.userInfo.nickname, other.userInfo.nickname);
        assertEquals(own.content, other.content);
        assertTrue(LiveCommentIdentity.isOwn(own, "123"));
        assertFalse(LiveCommentIdentity.isOwn(other, "123"));
        assertFalse(LiveCommentIdentity.isOwn(new SelfFlagOnly(), "123"));
    }

    @Test public void accountAndSenderChangesAreReadAfterMetadataHasBeenCached() {
        Message message = new Message(new User(123L), "hello");
        assertTrue(LiveCommentIdentity.isOwn(message, "123"));
        assertFalse(LiveCommentIdentity.isOwn(message, "456"));
        message.userInfo = new User(456L);
        assertTrue(LiveCommentIdentity.isOwn(message, "456"));
        assertFalse(LiveCommentIdentity.isOwn(message, "123"));
    }

    @Test public void missingUnknownAndInvalidCurrentUsersFailOpen() {
        Message message = new Message(new User(123L), "hello");
        for (String current : new String[]{null, "", "0", "-1", "+123", " 123", "123 ", "1.23",
                "NaN", "true", "9223372036854775808", "１２３"}) {
            assertFalse(String.valueOf(current), LiveCommentIdentity.isOwn(message, current));
        }
        assertFalse(LiveCommentIdentity.isOwn(null, "123"));
        assertFalse(LiveCommentIdentity.isOwn(new Object(), "123"));
        assertFalse(LiveCommentIdentity.isOwn(new Message(null, "hello"), "123"));
        // A regular JVM has no TikTok account service, so the production entry must fail open.
        assertFalse(LiveCommentIdentity.isOwn(message));
    }

    @Test public void integralAndDecimalStringIdsAreAcceptedWithoutLossOfPrecision() {
        for (Object id : new Object[]{(byte) 123, (short) 123, 123, 123L, "123", "000123"}) {
            assertTrue(id.getClass().getSimpleName(), LiveCommentIdentity.isOwn(new FlexibleMessage(id), "123"));
        }
        assertTrue(LiveCommentIdentity.isOwn(new FlexibleMessage("9223372036854775807"),
                "9223372036854775807"));
    }

    @Test public void unsupportedAndInvalidSenderIdTypesAreNeverCoerced() {
        for (Object id : new Object[]{null, "", "0", "-1", "+123", " 123 ", "123.0", "123e0",
                "9223372036854775808", 0, -1, -123L, 123.0, 123.0f, true,
                new Object() { @Override public String toString() { return "123"; } }}) {
            assertFalse(String.valueOf(id), LiveCommentIdentity.isOwn(new FlexibleMessage(id), "123"));
        }
    }

    @Test public void namedLegacyGettersAndInheritedFieldsWork() {
        assertTrue(LiveCommentIdentity.isOwn(new GetterMessage(), "123"));
        assertTrue(LiveCommentIdentity.isOwn(new DirectMessage(), "123"));
        assertTrue(LiveCommentIdentity.isOwn(new InheritedMessage(), "123"));
        assertTrue(LiveCommentIdentity.isOwn(new StringIdMessage(), "123"));
    }

    @Test public void throwingGettersAndStaticAuthorFieldsCannotHideUnknownIdentity() {
        assertFalse(LiveCommentIdentity.isOwn(new ThrowingMessage(), "123"));
        assertFalse(LiveCommentIdentity.isOwn(new Message(new ThrowingUser(), "hello"), "123"));
        assertFalse(LiveCommentIdentity.isOwn(new StaticMessage(), "123"));
    }

    private static class User {
        final long id;
        final String nickname = "same nickname";
        User(long id) { this.id = id; }
        public long getId() { return id; }
    }

    private static class Message {
        public User userInfo;
        final String content;
        Message(User userInfo, String content) { this.userInfo = userInfo; this.content = content; }
    }

    private static final class FlexibleMessage {
        private final Object id;
        FlexibleMessage(Object id) { this.id = id; }
        public Object getUserId() { return id; }
    }

    private static final class GetterMessage {
        public User getUser() { return new User(123L); }
    }

    private static final class DirectMessage {
        public long getUserId() { return 123L; }
    }

    private static final class InheritedMessage extends Message {
        InheritedMessage() { super(new User(123L), "hello"); }
    }

    private static final class StringIdUser {
        public String getIdStr() { return "123"; }
    }

    private static final class StringIdMessage {
        public Object userInfo = new StringIdUser();
    }

    private static final class ThrowingMessage {
        public User getUser() { throw new IllegalStateException("unavailable"); }
    }

    private static final class ThrowingUser extends User {
        ThrowingUser() { super(123L); }
        @Override public long getId() { throw new IllegalStateException("unavailable"); }
    }

    private static final class StaticMessage {
        public static User userInfo = new User(123L);
    }

    private static final class SelfFlagOnly {
        public boolean isSelf = true;
        public String nickname = "same nickname";
        public String content = "same comment";
    }
}
