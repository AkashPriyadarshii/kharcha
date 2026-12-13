import React from 'react';
import { StyleSheet, Text, TextInput, View } from 'react-native';
import { Plus } from 'phosphor-react-native/src/icons/Plus';
import { Trash } from 'phosphor-react-native/src/icons/Trash';
import { useKharchaStore } from '../store/useKharchaStore';
import { AlloFont, Palette, Radius, Space } from '../theme/tokens';
import type { RuleAction } from '../utils/ruleEngine';
import { PressableScale } from './PressableScale';

/**
 * Structured action editor for the three lite rule actions. Edits flow
 * through onChange only; the store is written when the parent screen saves
 * a draft that validateRule accepted. Switching to blockSave drops the
 * value key entirely, matching the engine's value-must-be-absent rule.
 */
const ACTION_TYPES: { type: RuleAction['type']; label: string }[] = [
  { type: 'setCategory', label: 'Set category' },
  { type: 'renameMerchant', label: 'Rename merchant' },
  { type: 'blockSave', label: 'Block save' },
];

const MAX_ACTIONS = 5;

interface Props {
  actions: RuleAction[];
  onChange: (next: RuleAction[]) => void;
  disabled?: boolean;
  /** Visible category names offered as setCategory suggestions (tap fills the input). */
  categories: string[];
}

interface ChipProps {
  label: string;
  selected: boolean;
  disabled?: boolean;
  accessibilityLabel: string;
  onPress: () => void;
}

function Chip({ label, selected, disabled, accessibilityLabel, onPress }: ChipProps) {
  const themeMode = useKharchaStore((s) => s.themeMode);
  const theme = Palette[themeMode];
  return (
    <PressableScale
      disabled={disabled}
      onPress={onPress}
      accessibilityRole="button"
      accessibilityLabel={accessibilityLabel}
      accessibilityState={{ selected, disabled: disabled === true }}
      hitSlop={4}
      style={[
        styles.chip,
        {
          backgroundColor: selected ? theme.accent : theme.surface3,
          borderColor: selected ? theme.accent : theme.hairline,
        },
      ]}
    >
      <Text style={[styles.chipText, { color: selected ? theme.accentInk : theme.ink2 }]}>{label}</Text>
    </PressableScale>
  );
}

interface RowProps {
  action: RuleAction;
  index: number;
  disabled?: boolean;
  canRemove: boolean;
  categories: string[];
  onChange: (next: RuleAction) => void;
  onRemove: () => void;
}

function ActionRow({ action, index, disabled, canRemove, categories, onChange, onRemove }: RowProps) {
  const themeMode = useKharchaStore((s) => s.themeMode);
  const theme = Palette[themeMode];
  const rowNo = index + 1;
  const value = typeof action.value === 'string' ? action.value : '';

  const handleType = (type: RuleAction['type']) => {
    if (type === 'blockSave') {
      onChange({ type: 'blockSave' });
      return;
    }
    onChange({ type, value });
  };

  return (
    <View style={[styles.rowCard, { backgroundColor: theme.surface1, borderColor: theme.hairline }]}>
      <Text style={[styles.label, { color: theme.ink2 }]}>Action</Text>
      <View style={styles.chips}>
        {ACTION_TYPES.map((option) => (
          <Chip
            key={option.type}
            label={option.label}
            selected={action.type === option.type}
            disabled={disabled}
            accessibilityLabel={`Action ${rowNo} type ${option.label}`}
            onPress={() => handleType(option.type)}
          />
        ))}
      </View>

      {action.type === 'blockSave' ? (
        <Text style={[styles.helperText, { color: theme.ink3 }]}>
          {"Matching transactions won't be saved"}
        </Text>
      ) : (
        <>
          <Text style={[styles.label, { color: theme.ink2 }]}>Value</Text>
          <TextInput
            value={value}
            onChangeText={(next) => onChange({ type: action.type, value: next })}
            editable={!disabled}
            placeholder={action.type === 'setCategory' ? 'e.g. Food' : 'New merchant name'}
            placeholderTextColor={theme.ink3}
            maxLength={60}
            returnKeyType="done"
            accessibilityLabel={
              action.type === 'setCategory'
                ? `Action ${rowNo} category`
                : `Action ${rowNo} merchant name`
            }
            accessibilityState={{ disabled: disabled === true }}
            style={[
              styles.input,
              { backgroundColor: theme.surface2, borderColor: theme.hairlineStrong, color: theme.ink },
            ]}
          />
          {action.type === 'setCategory' && categories.length > 0 ? (
            <View style={styles.chips}>
              {categories.map((name) => (
                <Chip
                  key={name}
                  label={name}
                  selected={value === name}
                  disabled={disabled}
                  accessibilityLabel={`Action ${rowNo} use category ${name}`}
                  onPress={() => onChange({ type: 'setCategory', value: name })}
                />
              ))}
            </View>
          ) : null}
        </>
      )}

      <PressableScale
        disabled={disabled || !canRemove}
        onPress={onRemove}
        accessibilityRole="button"
        accessibilityLabel={`Remove action ${rowNo}`}
        accessibilityHint={canRemove ? undefined : 'A rule needs at least one action'}
        accessibilityState={{ disabled: disabled === true || !canRemove }}
        hitSlop={8}
        style={[
          styles.removeBtn,
          { backgroundColor: theme.surface2, borderColor: theme.hairline },
        ]}
      >
        <Trash size={15} color={canRemove && !disabled ? theme.warn : theme.ink3} />
        <Text style={[styles.removeText, { color: canRemove && !disabled ? theme.warn : theme.ink3 }]}>
          Remove action
        </Text>
      </PressableScale>
    </View>
  );
}

export function RuleActionEditor({ actions, onChange, disabled, categories }: Props) {
  const themeMode = useKharchaStore((s) => s.themeMode);
  const theme = Palette[themeMode];
  const atMax = actions.length >= MAX_ACTIONS;

  const updateAt = (index: number, next: RuleAction) => {
    const copy = [...actions];
    copy[index] = next;
    onChange(copy);
  };

  const removeAt = (index: number) => {
    onChange(actions.filter((_, i) => i !== index));
  };

  const addAction = () => {
    if (atMax) return;
    onChange([...actions, { type: 'setCategory', value: '' }]);
  };

  return (
    <View style={styles.container}>
      {actions.map((action, index) => (
        <ActionRow
          key={index}
          action={action}
          index={index}
          disabled={disabled}
          canRemove={actions.length > 1}
          categories={categories}
          onChange={(next) => updateAt(index, next)}
          onRemove={() => removeAt(index)}
        />
      ))}
      <PressableScale
        disabled={disabled || atMax}
        onPress={addAction}
        accessibilityRole="button"
        accessibilityLabel="Add action"
        accessibilityHint={atMax ? `A rule can have at most ${MAX_ACTIONS} actions` : undefined}
        accessibilityState={{ disabled: disabled === true || atMax }}
        hitSlop={8}
        style={[styles.addBtn, { backgroundColor: theme.surface2, borderColor: theme.hairline }]}
      >
        <Plus size={16} color={theme.ink} />
        <Text style={[styles.addText, { color: theme.ink }]}>Add action</Text>
      </PressableScale>
    </View>
  );
}

const styles = StyleSheet.create({
  container: { gap: Space[3] },
  rowCard: {
    borderWidth: 1,
    borderRadius: Radius.lg,
    padding: Space[4],
    gap: Space[2],
  },
  label: {
    fontSize: 11,
    fontFamily: AlloFont.semiBold,
    marginBottom: 2,
  },
  chips: {
    flexDirection: 'row',
    flexWrap: 'wrap',
    gap: 8,
    marginBottom: Space[2],
  },
  chip: {
    minHeight: 44,
    paddingHorizontal: 12,
    borderRadius: Radius.pill,
    borderWidth: 1,
    justifyContent: 'center',
  },
  chipText: {
    fontSize: 12,
    fontFamily: AlloFont.semiBold,
  },
  input: {
    minHeight: 48,
    borderRadius: Radius.sm,
    borderWidth: 1,
    paddingHorizontal: 14,
    fontSize: 16,
    fontFamily: AlloFont.semiBold,
    marginBottom: Space[2],
  },
  helperText: {
    fontSize: 12,
    fontFamily: AlloFont.medium,
    marginBottom: Space[2],
  },
  removeBtn: {
    flexDirection: 'row',
    alignItems: 'center',
    alignSelf: 'flex-end',
    gap: Space[2],
    minHeight: 44,
    paddingHorizontal: Space[3],
    borderRadius: Radius.pill,
    borderWidth: 1,
  },
  removeText: {
    fontSize: 13,
    fontFamily: AlloFont.bold,
    lineHeight: 17,
  },
  addBtn: {
    flexDirection: 'row',
    alignItems: 'center',
    alignSelf: 'flex-start',
    gap: Space[2],
    minHeight: 44,
    paddingHorizontal: Space[3],
    borderRadius: Radius.pill,
    borderWidth: 1,
  },
  addText: {
    fontSize: 13,
    fontFamily: AlloFont.bold,
    lineHeight: 17,
  },
});
