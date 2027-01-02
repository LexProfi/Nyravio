/*
 * Nyravio — Design-system regression gate.
 * Copyright (c) 2026 Aleksandr Listopad. SPDX-License-Identifier: Apache-2.0
 * No third-party packages: usable locally and in CI.
 */
import { readdirSync, readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = fileURLToPath(new URL('../', import.meta.url));
const read = (file) => readFileSync(resolve(root, file), 'utf8');
const app = read('src/app.css');
const tokens = read('src/lib/theme/tokens.css');
const errors = [];
const assert = (condition, message) => {
	if (!condition) errors.push(message);
};

const themeMap = [...app.matchAll(/^\s*(--[\w-]+): var\((--nyr-[\w-]+)\);$/gm)];
assert(app.includes('@theme inline {'), 'Tailwind theme must use inline semantic aliases');
assert(themeMap.length >= 59, `Unexpected Tailwind theme binding count: ${themeMap.length}`);

for (const [, publicName, sourceName] of themeMap) {
	assert(sourceName === `--nyr-${publicName.slice(2)}`, `Wrong theme source for ${publicName}`);
	assert(
		tokens.includes(`${publicName}: var(${sourceName});`),
		`Missing public token: ${publicName}`
	);
	assert(
		tokens.split('\n').some((line) => line.trim().startsWith(`${sourceName}:`)),
		`Missing source: ${sourceName}`
	);
}

for (const css of [app, tokens]) {
	for (const match of css.matchAll(/^\s*(--[\w-]+): var\(\1\);$/gm)) {
		errors.push(`Circular custom property: ${match[1]}`);
	}
}

const light = tokens.slice(0, tokens.indexOf(':root.dark {'));
const darkStart = tokens.indexOf(':root.dark {');
const dark = tokens.slice(darkStart, tokens.indexOf('\n:root {', darkStart));
for (const [, publicName, sourceName] of themeMap) {
	if (!publicName.startsWith('--color-')) continue;
	assert(light.includes(`${sourceName}:`), `Light theme missing ${sourceName}`);
	assert(dark.includes(`${sourceName}:`), `Dark theme missing ${sourceName}`);
}

function color(section, name) {
	const line = section.split('\n').find((entry) => entry.trim().startsWith(`${name}: oklch(`));
	const match = line?.match(/oklch\(([\d.]+) ([\d.]+) ([\d.]+)\)/);
	return match ? match.slice(1).map(Number) : null;
}

function luminance([L, C, hue]) {
	const angle = (hue * Math.PI) / 180;
	const a = C * Math.cos(angle);
	const b = C * Math.sin(angle);
	const l = (L + 0.3963377774 * a + 0.2158037573 * b) ** 3;
	const m = (L - 0.1055613458 * a - 0.0638541728 * b) ** 3;
	const s = (L - 0.0894841775 * a - 1.291485548 * b) ** 3;
	const red = 4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s;
	const green = -1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s;
	const blue = -0.0041960863 * l - 0.7034186147 * m + 1.707614701 * s;
	return 0.2126 * red + 0.7152 * green + 0.0722 * blue;
}

function ratio(a, b) {
	if (!a || !b) return 0;
	const [bright, darkLum] = [luminance(a), luminance(b)].sort((x, y) => y - x);
	return (bright + 0.05) / (darkLum + 0.05);
}

for (const [name, section] of [
	['light', light],
	['dark', dark]
]) {
	const surface = color(section, '--nyr-color-surface-elevated');
	const link = color(section, '--nyr-color-link');
	const emphasis = color(section, '--nyr-color-accent-emphasis');
	const bg = color(section, '--nyr-color-bg');
	const accent = color(section, '--nyr-color-accent');
	const onAccent = color(section, '--nyr-color-accent-text');
	assert(ratio(link, surface) >= 4.5, `${name}: links fall below 4.5:1`);
	assert(ratio(emphasis, bg) >= 4.5, `${name}: emphasis falls below 4.5:1`);
	assert(ratio(onAccent, accent) >= 4.5, `${name}: accent buttons fall below 4.5:1`);
}

function collectStyleSources(dir) {
	const files = [];
	for (const entry of readdirSync(resolve(root, dir), { withFileTypes: true })) {
		const file = dir + '/' + entry.name;
		if (entry.isDirectory()) {
			files.push(...collectStyleSources(file));
		} else if (entry.isFile() && (file.endsWith('.svelte') || file.endsWith('.css'))) {
			files.push(file);
		}
	}
	return files;
}

// All view components, not only the components changed in a particular pull request.
const files = collectStyleSources('src').filter((file) => file !== 'src/lib/theme/tokens.css');

const globals = new Set(
	[tokens, app].flatMap((css) => [...css.matchAll(/--[\w-]+(?=\s*:)/g)].map(([name]) => name))
);
for (const file of files) {
	const source = read(file);
	const styles = source.includes('<style>') ? source.slice(source.indexOf('<style>')) : '';
	const local = new Set([...source.matchAll(/--[\w-]+(?=\s*:)/g)].map(([name]) => name));
	for (const [, name] of styles.matchAll(/var\((--[\w-]+)/g)) {
		if (name.startsWith('--shiki-')) continue; // Runtime style vars injected by Shiki
		assert(globals.has(name) || local.has(name), `${file}: undefined ${name}`);
	}
}

for (const file of [
	'src/lib/components/ChatComposer.svelte',
	'src/routes/(app)/prompts/+page.svelte'
]) {
	assert(!read(file).includes("[data-theme='dark']"), `${file}: obsolete dark-theme selector`);
}

const radioGroup = read('src/lib/components/SettingsRadioGroup.svelte');
assert(
	radioGroup.includes('class="radio-indicator"'),
	'Settings must use a real native radio indicator'
);
assert(
	radioGroup.includes('.radio-indicator:checked'),
	'Settings must render checked state directly'
);
assert(
	!radioGroup.includes('position: absolute;'),
	'Settings radios must remain in normal document flow'
);
const settingsRow = read('src/lib/components/SettingsRow.svelte');
assert(
	settingsRow.includes('<section class="settings-section">'),
	'Settings rows must use a section for their layout'
);
for (const name of ['Display', 'Accessibility', 'Chat', 'Notifications']) {
	const tab = read(`src/lib/components/Settings${name}Tab.svelte`);
	assert(tab.includes('<SettingsRow'), `${name} must use shared preference rows`);
	assert(
		![settingsRow, tab].some((source) => source.includes('<fieldset class="settings-section">')),
		`${name} must avoid unstable fieldset flex layout`
	);
}
const settingsPage = read('src/routes/(app)/settings/+page.svelte');
assert(
	settingsPage.includes('scrollbar-gutter: stable;'),
	'Settings page scrollbar must not shift grid width'
);
const chatMessage = read('src/lib/components/ChatMessage.svelte');
assert(
	chatMessage.includes('width: fit-content;'),
	'User chat bubble should hug its message content'
);
assert(
	chatMessage.indexOf('<MessageActions') > chatMessage.indexOf('class="message-content"'),
	'Message actions must follow content in reading order'
);
const messageActions = read('src/lib/components/MessageActions.svelte');
assert(
	messageActions.includes('bottom: calc(-1 * var(--space-5))'),
	'Message actions must sit below the text instead of covering it'
);
const chatPage = read('src/routes/(app)/chat/[id]/+page.svelte');
assert(chatPage.includes('class="message-row"'), 'Chat messages need a shrink-safe row container');
assert(chatPage.includes('message-row--chat'), 'Chat action lane must reserve vertical space');
assert(chatPage.includes('gap: var(--space-2);'), 'Chat messages must have consistent rhythm');
assert(
	read('src/lib/components/ModelPickerItem.svelte').includes('class="picker-item-shell"'),
	'Missing separated model controls'
);
const settingsTabsSource = read('src/lib/components/SettingsTabs.svelte');
const settingsTabsStyle = settingsTabsSource.match(/\.settings-tabs\s*\{([^}]+)\}/)?.[1] ?? '';
const settingsTabButtonStyle = settingsTabsSource.match(/\.tab-button\s*\{([^}]+)\}/)?.[1] ?? '';
assert(
	/overflow-x:\s*auto;/.test(settingsTabsStyle),
	'Settings tabs must remain horizontally scrollable'
);
assert(/overflow-y:\s*hidden;/.test(settingsTabsStyle), 'Settings tabs must not scroll vertically');
assert(
	!/margin-bottom:\s*-\d/.test(settingsTabButtonStyle),
	'Settings tab underline must not overflow its container'
);
assert(
	read('src/routes/(app)/chat/[id]/+page.svelte').includes('breakpointStore.isWide'),
	'Canvas must not cramp medium screens'
);
assert(
	read('src/routes/(app)/+page.svelte').includes('var(--chat-content-width)'),
	'New-chat width must match conversation'
);

if (errors.length) {
	for (const error of errors) console.error(`DESIGN ERROR: ${error}`);
	process.exitCode = 1;
} else {
	console.log(
		`Design system audit passed: ${themeMap.length} bindings, 2 themes, ${files.length} components.`
	);
}
