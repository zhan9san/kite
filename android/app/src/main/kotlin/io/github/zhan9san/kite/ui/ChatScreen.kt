package io.github.zhan9san.kite.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.zhan9san.kite.Ask
import io.github.zhan9san.kite.ChatRow
import io.github.zhan9san.kite.ChatState
import io.github.zhan9san.kite.Item
import io.github.zhan9san.kite.KiteViewModel
import io.github.zhan9san.kite.Link
import io.github.zhan9san.kite.R
import io.github.zhan9san.kite.ToolAction
import io.github.zhan9san.kite.chatRows
import io.github.zhan9san.kite.questionAnswers
import io.github.zhan9san.kite.textWithoutPictures
import io.github.zhan9san.kite.toolAction
import io.github.zhan9san.kite.toolCounts

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(model: KiteViewModel) {
    val chat by model.chat.collectAsStateWithLifecycle()
    val connection by model.connection.collectAsStateWithLifecycle()
    val root by model.root.collectAsStateWithLifecycle()
    val problem by model.problem.collectAsStateWithLifecycle()
    val host by model.host.collectAsStateWithLifecycle()
    val state = chat
    var menu by remember { mutableStateOf(false) }
    var details by remember { mutableStateOf(false) }
    var text by remember { mutableStateOf("") }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton(onClick = { model.back() }) { Icon(painterResource(R.drawable.ic_arrow_back), stringResource(R.string.back)) } },
                title = {
                    Column {
                        Text(state?.session?.title ?: stringResource(R.string.loading), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        state?.session?.let {
                            Text(
                                projectName(it.folder, root),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                },
                actions = {
                    if (state?.running == true) {
                        IconButton(onClick = { model.stop() }) {
                            Icon(painterResource(R.drawable.ic_stop), stringResource(R.string.stop), tint = MaterialTheme.colorScheme.error)
                        }
                    }
                    Box {
                        IconButton(onClick = { menu = true }) { Icon(painterResource(R.drawable.ic_more_vert), stringResource(R.string.more)) }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(text = { Text(stringResource(R.string.details)) }, enabled = state != null, onClick = {
                                menu = false
                                details = true
                            })
                        }
                    }
                },
            )
        },
        bottomBar = {
            Column(Modifier.navigationBarsPadding().imePadding()) {
                for (ask in state?.asks.orEmpty()) {
                    key(ask.id) { AskCard(ask, model) }
                }
                Composer(text, { text = it }, stringResource(R.string.message_hint), canSend = state != null && connection == Link.State.Connected && text.isNotBlank()) {
                    model.send(text.trim())
                    text = ""
                }
            }
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            ConnectionBanner(connection, problem, host?.shownName.orEmpty(), onRetry = { model.retry() })
            if (state == null) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            } else {
                val connected = connection == Link.State.Connected
                val id = state.session.id
                val pictures = remember(model, id, connected) { PictureSource(connected) { model.picture(id, it) } }
                CompositionLocalProvider(LocalPictures provides pictures) { Messages(state, Modifier.weight(1f)) }
            }
        }
    }

    if (details && state != null) {
        val session = state.session
        AlertDialog(
            onDismissRequest = { details = false },
            title = { Text(stringResource(R.string.details)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Detail(stringResource(R.string.details_folder), if (session.folder.isEmpty()) root else "$root/${session.folder}")
                    session.branch?.let { Detail(stringResource(R.string.details_branch), it) }
                    state.model?.let { Detail(stringResource(R.string.details_model), it) }
                    state.mode?.let { Detail(stringResource(R.string.details_mode), it) }
                }
            },
            confirmButton = { TextButton(onClick = { details = false }) { Text(stringResource(R.string.close)) } },
        )
    }
}

@Composable
private fun Detail(label: String, value: String) {
    Column {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        SelectionContainer { Text(value, style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace) }
    }
}

@Composable
private fun Messages(state: ChatState, modifier: Modifier) {
    val list = rememberLazyListState()
    val count = state.items.size + (if (state.draft != null) 1 else 0)
    val lastText = state.items.lastOrNull()
    LaunchedEffect(count, state.draft?.length, lastText) {
        val total = list.layoutInfo.totalItemsCount
        val lastVisible = list.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
        if (total > 0 && (lastVisible >= total - 3 || list.firstVisibleItemIndex == 0)) list.scrollToItem(total - 1)
    }
    LazyColumn(modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        if (state.truncated) {
            item(key = "truncated") { Notice(stringResource(R.string.truncated), error = false) }
        }
        items(chatRows(state.items), key = { it.key }) { row ->
            when (row) {
                is ChatRow.One -> ItemView(row.item)
                is ChatRow.Tools -> ToolGroup(row)
            }
        }
        if (state.draft != null) {
            item(key = "draft") { Markdown(state.draft.ifEmpty { "…" }, streaming = true) }
        } else if (state.status == "running") {
            item(key = "working") {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    Text(stringResource(R.string.working), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
private fun ItemView(item: Item) {
    when (item.kind) {
        "user" -> Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
            PictureRow(item.pictures)
            val text = textWithoutPictures(item.text, item.pictures).orEmpty()
            if (text.isNotBlank()) Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomEnd = 4.dp, bottomStart = 20.dp),
                modifier = Modifier.widthIn(max = 320.dp),
            ) {
                SelectionContainer {
                    Text(text, modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp), style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
        "text" -> Markdown(item.text.orEmpty())
        "tool" -> ToolBox {
            ToolBody(item)
            PictureRow(item.pictures)
        }
        else -> Notice(item.text.orEmpty(), error = item.level == "error")
    }
}

@Composable
private fun Notice(text: String, error: Boolean) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth(),
    )
}

/** Tool calls sit in a quiet rounded box, so Claude's words stand out. */
@Composable
private fun ToolBox(content: @Composable () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth().animateContentSize(),
    ) { Column { content() } }
}

/** Several tool calls in a row: one line saying what runs now, or how many ran, until opened. */
@Composable
private fun ToolGroup(group: ChatRow.Tools) {
    var open by remember(group.key) { mutableStateOf(false) }
    val running = group.running
    val status = when {
        running != null -> null
        group.failed > 0 -> "error"
        else -> "done"
    }
    ToolBox {
        ToolHeader(status, running?.let { toolLabel(it) } ?: toolSummary(group.items), open) { open = !open }
        if (open) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            for (item in group.items) key(item.id) { ToolBody(item) }
        }
        // Shown while the group is closed too: a picture is often what you are waiting for.
        PictureRow(group.items.flatMap { it.pictures })
    }
}

@Composable
private fun ToolBody(item: Item) {
    var open by remember(item.id) { mutableStateOf(false) }
    val detail = item.detail?.takeIf { it.isNotBlank() }
    val output = textWithoutPictures(item.output, item.pictures)?.takeIf { it.isNotBlank() }
    ToolHeader(item.status, toolLabel(item), open, if (detail != null || output != null) ({ open = !open }) else null)
    if (open) {
        Column(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            detail?.let { if (item.name == PLAN_TOOL) Markdown(it) else Code(it) }
            output?.let {
                Text(stringResource(R.string.output), style = MaterialTheme.typography.labelSmall)
                Code(it)
            }
        }
    }
}

@Composable
private fun ToolHeader(status: String?, title: String, open: Boolean, onClick: (() -> Unit)?) {
    Row(
        Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.size(18.dp), contentAlignment = Alignment.Center) {
            when (status) {
                "error" -> Icon(painterResource(R.drawable.ic_error), stringResource(R.string.tool_failed), tint = MaterialTheme.colorScheme.error)
                "done" -> Icon(painterResource(R.drawable.ic_check), stringResource(R.string.tool_done), tint = MaterialTheme.colorScheme.primary)
                // The daemon marks a call "running" until its result arrives.
                else -> CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
            }
        }
        Text(
            title,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = if (open) 4 else 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (onClick != null) {
            Icon(
                painterResource(R.drawable.ic_expand_more),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp).rotate(if (open) 180f else 0f),
            )
        }
    }
}

/** Claude's plan, which it asks to leave plan mode with, is Markdown. */
private const val PLAN_TOOL = "ExitPlanMode"

@Composable
private fun Code(text: String, maxHeight: Int = 320) {
    Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(6.dp), modifier = Modifier.fillMaxWidth()) {
        SelectionContainer {
            Text(
                text,
                fontFamily = FontFamily.Monospace,
                style = MaterialTheme.typography.bodySmall,
                softWrap = false,
                modifier = Modifier
                    .heightIn(max = maxHeight.dp)
                    .verticalScroll(rememberScrollState())
                    .horizontalScroll(rememberScrollState())
                    .padding(8.dp),
            )
        }
    }
}

@Composable
private fun AskCard(ask: Ask, model: KiteViewModel) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
        shape = RoundedCornerShape(20.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 3.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
    ) {
        Column(Modifier.padding(16.dp).heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val question = ask.kind == "question" && ask.questions != null
            Text(stringResource(if (question) R.string.ask_question_label else R.string.ask_approval_label), style = MaterialTheme.typography.labelMedium)
            if (question) {
                QuestionForm(ask, model)
            } else {
                val plan = ask.tool == PLAN_TOOL && ask.detail.isNotBlank()
                // "Bash: npm test" above a box showing "npm test" says it twice; "Allow Bash?" reads better.
                val header = when {
                    plan -> stringResource(R.string.ask_plan)
                    ask.detail.isNotBlank() && ask.title.startsWith(ask.tool + ":") -> stringResource(R.string.ask_allow, ask.tool)
                    else -> ask.title
                }
                Text(header, style = MaterialTheme.typography.titleMedium)
                if (plan) {
                    Box(Modifier.heightIn(max = 280.dp).verticalScroll(rememberScrollState())) { Markdown(ask.detail) }
                } else if (ask.detail.isNotBlank()) {
                    Code(ask.detail, maxHeight = 200)
                }
                ask.reason?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { model.answer(ask, "deny") }, colors = onCard(), modifier = Modifier.weight(1f).height(48.dp)) { Text(stringResource(R.string.deny)) }
                    Button(onClick = { model.answer(ask, "allow") }, modifier = Modifier.weight(1f).height(48.dp)) { Text(stringResource(R.string.allow)) }
                }
                ask.always?.let { label ->
                    TextButton(onClick = { model.answer(ask, "always") }, modifier = Modifier.fillMaxWidth()) {
                        Text(label, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                    }
                }
            }
        }
    }
}

/** Outlined buttons that stay readable on the ask card's color. */
@Composable
private fun onCard() = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onTertiaryContainer)

@Composable
private fun QuestionForm(ask: Ask, model: KiteViewModel) {
    val questions = ask.questions.orEmpty()
    val chosen = remember(ask.id) { mutableStateMapOf<String, Set<String>>() }
    val typed = remember(ask.id) { mutableStateMapOf<String, String>() }
    Text(ask.title, style = MaterialTheme.typography.titleMedium)
    for (q in questions) {
        if (q.header.isNotBlank()) Text(q.header.uppercase(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
        Text(q.question, style = MaterialTheme.typography.bodyMedium)
        for (option in q.options) {
            val selected = option.label in chosen[q.question].orEmpty()
            val toggle = {
                val current = chosen[q.question].orEmpty()
                chosen[q.question] = when {
                    q.multiSelect && selected -> current - option.label
                    q.multiSelect -> current + option.label
                    else -> setOf(option.label)
                }
                if (!q.multiSelect) typed.remove(q.question)
            }
            Row(Modifier.fillMaxWidth().clickable(onClick = toggle), verticalAlignment = Alignment.CenterVertically) {
                if (q.multiSelect) Checkbox(checked = selected, onCheckedChange = { toggle() }) else RadioButton(selected = selected, onClick = toggle)
                Column {
                    Text(option.label, style = MaterialTheme.typography.bodyMedium)
                    if (option.description.isNotBlank()) Text(option.description, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        OutlinedTextField(
            value = typed[q.question].orEmpty(),
            onValueChange = {
                typed[q.question] = it
                if (!q.multiSelect && it.isNotBlank()) chosen.remove(q.question)
            },
            placeholder = { Text(stringResource(R.string.other_answer)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
    }
    val answers = questionAnswers(questions, chosen, typed)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { model.answer(ask, "deny") }, colors = onCard(), modifier = Modifier.weight(1f)) { Text(stringResource(R.string.skip)) }
        Button(onClick = { answers?.let { model.answer(ask, "allow", it) } }, enabled = answers != null, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.submit)) }
    }
}

/** "Read Store.kt", or "Reading Store.kt" while it runs; a command in Claude's own words when it gave them. */
@Composable
private fun toolLabel(item: Item): String {
    val action = toolAction(item)
    val now = item.running
    val file = action.target ?: stringResource(R.string.tool_a_file)
    return when (action.kind) {
        ToolAction.Kind.Command -> action.target ?: stringResource(if (now) R.string.tool_command_now else R.string.tool_command)
        ToolAction.Kind.Read -> stringResource(if (now) R.string.tool_read_now else R.string.tool_read, file)
        ToolAction.Kind.Edit -> stringResource(if (now) R.string.tool_edit_now else R.string.tool_edit, file)
        ToolAction.Kind.Write -> stringResource(if (now) R.string.tool_write_now else R.string.tool_write, file)
        ToolAction.Kind.Search -> stringResource(if (now) R.string.tool_search_now else R.string.tool_search)
        ToolAction.Kind.Web -> stringResource(if (now) R.string.tool_web_now else R.string.tool_web)
        ToolAction.Kind.WebSearch -> stringResource(if (now) R.string.tool_web_search_now else R.string.tool_web_search)
        ToolAction.Kind.Helper -> action.target ?: stringResource(if (now) R.string.tool_helper_now else R.string.tool_helper)
        ToolAction.Kind.Plan -> stringResource(if (now) R.string.tool_plan_now else R.string.tool_plan)
        ToolAction.Kind.Question -> stringResource(if (now) R.string.tool_question_now else R.string.tool_question)
        ToolAction.Kind.Other -> stringResource(if (now) R.string.tool_other_now else R.string.tool_other, action.target ?: item.name.orEmpty())
    }
}

/** "Read 3 files, ran 2 commands" for a group of tool calls. */
@Composable
private fun toolSummary(items: List<Item>): String =
    toolCounts(items).map { (kind, count) ->
        val words = when (kind) {
            ToolAction.Kind.Command -> R.plurals.count_command
            ToolAction.Kind.Read -> R.plurals.count_read
            ToolAction.Kind.Edit -> R.plurals.count_edit
            ToolAction.Kind.Write -> R.plurals.count_write
            ToolAction.Kind.Search -> R.plurals.count_search
            ToolAction.Kind.Web -> R.plurals.count_web
            else -> R.plurals.count_other
        }
        pluralStringResource(words, count, count)
    }.joinToString(", ").replaceFirstChar { it.uppercase() }
