import { randomUUID } from 'expo-crypto'
import { transport } from '../../modules/kivio-transport'
import { stage } from '../stage'
import { createMobile } from './mobile'

export * from './types'
export const mobile = createMobile(transport, randomUUID, stage)
