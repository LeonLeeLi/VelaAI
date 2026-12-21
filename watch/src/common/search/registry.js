import tavily from './providers/tavily.js'
import deepseek from './providers/deepseek.js'
import exa from './providers/exa.js'

var adapters = [tavily, deepseek, exa]

export default function adapterFor(id) {
  for (var index = 0; index < adapters.length; index++) {
    if (adapters[index].id === id) return adapters[index]
  }
}
