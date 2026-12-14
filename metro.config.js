const { getDefaultConfig } = require('expo/metro-config')
const config = getDefaultConfig(__dirname)
const path = require('node:path')
const outputs = (path.join(__dirname, 'artifacts') + path.sep).replace(/[.*+?^${}()|[\]\\]/g, '\\$&')
config.resolver.blockList = new RegExp('^' + outputs)
const defaults = config.transformer.getTransformOptions
config.transformer.getTransformOptions = async (...args) => {
  const options = await defaults(...args)
  return { ...options, transform: { ...options.transform, inlineRequires: true } }
}
module.exports = config
