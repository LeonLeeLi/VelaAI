package com.leonlee.velaai

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
internal fun HistoryPage(conversations: List<Conversation>, open: (String) -> Unit) {
    LazyColumn(
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 15.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item { PageTitle("历史", "查看从手表同步的对话") }
        if (conversations.isEmpty()) {
            item {
                Panel {
                    GlyphBox(Glyph.HISTORY)
                    Text("暂无对话", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Caption("在手表上完成对话，再到设备页同步。")
                }
            }
        }
        items(conversations, key = { it.id }) { chat ->
            val messages = remember(chat.messages) { chat.visibleMessages() }
            Card(
                onClick = { open(chat.id) },
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            ) {
                Panel {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        GlyphBox(Glyph.HISTORY)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(chat.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Caption("${displayTime(chat.updated)} · ${messages.size} 条消息")
                        }
                        VelaGlyph(Glyph.CHEVRON)
                    }
                    val preview = messages.lastOrNull()?.content.orEmpty()
                    if (preview.isNotBlank()) {
                        Text(preview, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

@Composable
internal fun ConversationPage(
    conversation: Conversation,
    back: () -> Unit,
    rename: (String) -> Unit,
    delete: () -> Unit,
    notify: (String) -> Unit,
) {
    val context = LocalContext.current
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    val messages = remember(conversation.messages) { conversation.visibleMessages() }
    fun copy(text: String) {
        context.getSystemService(ClipboardManager::class.java)
            .setPrimaryClip(ClipData.newPlainText("VelaAI", text))
        notify("已复制。")
    }
    DetailTitle("对话详情", back)
    LazyColumn(
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(13.dp),
    ) {
        item {
            Panel {
                SectionTitle(conversation.title)
                Caption(displayTime(conversation.updated))
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(
                        enabled = messages.isNotEmpty(),
                        onClick = { copy(conversation.title + "\n\n" + conversation.asText()) },
                    ) { Text("复制对话") }
                    TextButton(onClick = { renaming = true }) { Text("重命名") }
                    TextButton(onClick = { deleting = true }) { Text("删除", color = MaterialTheme.colorScheme.error) }
                }
            }
        }
        if (messages.isEmpty()) item { Caption("这段对话没有消息。") }
        items(messages) { message ->
            Panel {
                Row(Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        if (message.role == "user") "我" else "助手",
                        fontWeight = FontWeight.SemiBold,
                        color = if (message.role == "user") MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    )
                    TextButton(enabled = message.content.isNotBlank(), onClick = { copy(message.content) }) { Text("复制") }
                }
                SelectionContainer { Text(message.content, style = MaterialTheme.typography.bodyLarge) }
            }
        }
    }
    if (renaming) TextEditDialog("重命名对话", "对话名称", conversation.title, { renaming = false }) {
        rename(it)
        renaming = false
    }
    if (deleting) ConfirmDelete("删除这段对话？", "删除将在下次同步时应用到手表。", { deleting = false }) {
        delete()
        deleting = false
    }
}
