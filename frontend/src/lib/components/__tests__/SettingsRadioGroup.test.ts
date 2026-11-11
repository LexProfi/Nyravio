/*
 * Nyravio — Open-Source AI Workspace
 * Copyright (c) 2026 Aleksandr Listopad.
 * SPDX-License-Identifier: Apache-2.0
 */
// @vitest-environment jsdom
import { afterEach, describe, expect, it, vi } from 'vitest';
import { cleanup, fireEvent, render, screen } from '@testing-library/svelte';
import SettingsRadioGroup from '../SettingsRadioGroup.svelte';

afterEach(() => cleanup());

const options = [
	{ value: 'auto', label: 'Auto', desc: 'Follow system settings' },
	{ value: 'manual', label: 'Manual', desc: 'Choose explicitly' }
];

describe('SettingsRadioGroup', () => {
	it('creates one named group with native radio controls', () => {
		render(SettingsRadioGroup, {
			name: 'example',
			label: 'Selection mode',
			value: 'auto',
			options,
			onchange: vi.fn()
		});
		const group = screen.getByRole('radiogroup', { name: 'Selection mode' });
		expect(group).toBeTruthy();
		const radios = screen.getAllByRole('radio') as HTMLInputElement[];
		expect(radios).toHaveLength(2);
		expect(radios.every((radio) => radio.name === 'example')).toBe(true);
		expect(radios[0].checked).toBe(true);
		expect(radios[1].checked).toBe(false);
	});

	it('includes descriptive, clickable labels', async () => {
		const onchange = vi.fn();
		render(SettingsRadioGroup, {
			name: 'example',
			label: 'Selection mode',
			value: 'auto',
			options,
			onchange
		});
		expect(screen.getByText('Follow system settings')).toBeTruthy();
		await fireEvent.click(screen.getByText('Manual'));
		expect(onchange).toHaveBeenCalledOnce();
		expect(onchange).toHaveBeenCalledWith('manual');
	});

	it('hides decorative selection indicators from assistive technology', () => {
		const { container } = render(SettingsRadioGroup, {
			name: 'example',
			label: 'Selection mode',
			value: 'manual',
			options,
			onchange: vi.fn()
		});
		expect(container.querySelectorAll('.radio-indicator[aria-hidden="true"]')).toHaveLength(2);
		expect((screen.getByRole('radio', { name: /Manual/ }) as HTMLInputElement).checked).toBe(true);
	});
});
